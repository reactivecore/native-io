package net.reactivecore.nativeio.http.websocket

import java.io.IOException
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicBoolean

import sttp.ws.{WebSocketClosed, WebSocketException, WebSocketFrame}

import net.reactivecore.nativeio.Connection
import net.reactivecore.nativeio.http.{HttpClientConnection, SwitchedConnection}

/**
 * An open WebSocket. One thread may receive while others send.
 *
 * @param subprotocol
 *   the subprotocol both sides agreed on
 */
final class WebSocket private (
    connection: Connection,
    client: Boolean,
    val subprotocol: Option[String],
    options: WebSocketOptions
) extends AutoCloseable {
  private val reader   = new FrameReader(connection, masked = !client, options.maxFrameBytes)
  private val incoming = new IncomingFrames(options.maxMessageBytes)
  private val outgoing = new OutgoingFrames(new FrameWriter(connection, masked = client), () => end())

  // Whether a thread receives
  private val receiving = new AtomicBoolean(false)

  @volatile private var closeReceived: Option[WebSocketFrame.Close] = None

  // Open until the connection is closed
  private val ended = new CountDownLatch(1)

  /**
   * Receives the next frame, blocking until it arrives. Fragments of a message arrive as data frames with
   * `finalFragment = false`. Answers a ping with a pong if `autoPong` is set, and a close frame with one; the
   * connection ends after the close frame.
   *
   * @throws sttp.ws.WebSocketClosed
   *   when the WebSocket was closed before, or the connection ends without a close frame
   * @throws WebSocketProtocolException
   *   when the peer broke the protocol; the WebSocket is closed with its code then
   * @throws InterruptedException
   *   when the thread is interrupted; the WebSocket is closed with 1001 (going away) then
   * @throws java.io.IOException
   *   when the connection fails
   * @throws IllegalStateException
   *   when another thread receives
   */
  def receive(): WebSocketFrame = {
    if (!receiving.compareAndSet(false, true)) {
      throw new IllegalStateException("Another thread receives")
    }
    try {
      receiveFrame()
    } finally {
      receiving.set(false)
    }
  }

  /**
   * Sends `frame`. A data frame with `finalFragment = false` starts or continues a fragmented message, which the next
   * data frame with `finalFragment = true` ends; control frames may come in between. A close frame closes the WebSocket
   * as `close` does, without waiting.
   *
   * @throws sttp.ws.WebSocketClosed
   *   when a close frame was sent before, or the connection ended
   * @throws IllegalArgumentException
   *   when `frame` has reserved bits, a control frame is longer than 125 bytes, or a close code is invalid
   * @throws java.io.IOException
   *   when the connection fails; it is closed then
   * @throws InterruptedException
   *   when the thread is interrupted while another thread sends
   */
  def send(frame: WebSocketFrame): Unit = {
    checkOpen()
    outgoing.send(frame, closeReceived)
    if (frame.isInstanceOf[WebSocketFrame.Close] && closeReceived.isDefined) {
      end()
    }
  }

  /** Closes with 1000 (normal closure), as `close(code, reason)` does. */
  def close(): Unit = close(CloseCode.Normal, "")

  /**
   * Sends a close frame unless one was sent, waits up to the `closeTimeout` for the peer's, and closes the connection.
   * Discards data frames that arrive meanwhile, unless another thread receives them.
   *
   * @throws IllegalArgumentException
   *   when `code` is invalid or `reason` is longer than 123 bytes in UTF-8; nothing is sent then
   * @throws InterruptedException
   *   when the thread is interrupted while waiting; the connection is closed then
   */
  def close(code: Int, reason: String): Unit = {
    val payload = OutgoingFrames.closePayload(code, reason)
    try {
      outgoing.closeOnce(payload)
      if (closeReceived.isEmpty && receiving.compareAndSet(false, true)) {
        try {
          connection.readDeadline = Some(options.closeTimeout.fromNow)
          while (closeReceived.isEmpty) {
            receiveFrame()
          }
        } finally {
          receiving.set(false)
        }
      } else if (closeReceived.isEmpty) {
        ended.await(options.closeTimeout.toNanos, TimeUnit.NANOSECONDS)
      }
    } catch {
      case _: IOException | _: WebSocketException => ()
    } finally {
      end()
    }
  }

  private def receiveFrame(): WebSocketFrame = {
    checkOpen()
    try {
      reader.read() match {
        case Some(frame) => react(incoming.accept(frame))
        case None        =>
          end()
          throw WebSocketClosed(None)
      }
    } catch {
      case e: WebSocketProtocolException =>
        failWith(e.code, e.getMessage)
        throw e
      case e: InterruptedException       =>
        failWith(CloseCode.GoingAway, "")
        throw e
      case e: IOException                =>
        end()
        throw e
    }
  }

  /** Answers a received ping and close frame. */
  private def react(frame: WebSocketFrame): WebSocketFrame = {
    frame match {
      case WebSocketFrame.Ping(payload) if options.autoPong => outgoing.pong(payload)
      case close: WebSocketFrame.Close                      =>
        closeReceived = Some(close)
        val code = close.statusCode
        outgoing.closeOnce(
          if (code == CloseCode.NoStatus) Array.emptyByteArray else OutgoingFrames.closePayload(code, "")
        )
        finish()
      case _                                                => ()
    }
    frame
  }

  /** Ends the connection after both close frames: a server at once, a client once the server ended it. */
  private def finish(): Unit = {
    if (client) {
      try {
        connection.readDeadline = Some(options.closeTimeout.fromNow)
        val buffer = new Array[Byte](CloseCode.Bytes)
        while (connection.read(buffer, 0, buffer.length) >= 0) {}
      } catch {
        case _: IOException => ()
      }
    }
    end()
  }

  /** Sends a close frame with `code` unless one was sent, and closes the connection. */
  private def failWith(code: Int, reason: String): Unit = {
    try {
      outgoing.closeOnce(OutgoingFrames.closePayload(code, reason.take(WebSocket.MaxReasonChars)))
    } finally {
      end()
    }
  }

  /** Throws `WebSocketClosed` once the peer's close frame arrived or the connection ended. */
  private def checkOpen(): Unit = {
    if (closeReceived.isDefined || ended.getCount == 0) {
      throw WebSocketClosed(closeReceived)
    }
  }

  private def end(): Unit = {
    connection.close()
    ended.countDown()
  }
}

/** Opens [[WebSocket]]s as a client or a server. */
object WebSocket {

  /**
   * Opens a WebSocket as a client: sends the handshake over `connection` and checks the server's answer.
   *
   * @param connection
   *   the connection to the server, before any request; owned by the WebSocket afterwards, and closed when this method
   *   throws
   * @param host
   *   the value of the `Host` header
   * @param target
   *   the request target, such as `/chat`
   * @param subprotocols
   *   the subprotocols to offer, in order of preference
   * @param options
   *   limits and timeouts of the WebSocket
   * @return
   *   the open WebSocket
   * @throws net.reactivecore.nativeio.http.HttpException
   *   with the status of the response, when the server does not open the WebSocket
   * @throws java.io.IOException
   *   when the connection fails
   * @throws InterruptedException
   *   when the thread is interrupted
   */
  def connect(
      connection: Connection,
      host: String,
      target: String,
      subprotocols: Seq[String] = Nil,
      options: WebSocketOptions = WebSocketOptions()
  ): WebSocket = {
    try {
      val http          = new HttpClientConnection(connection)
      val (head, key)   = WebSocketHandshake.request(host, target, subprotocols)
      http.writeRequest(head)
      val response      = http.readResponse()
      val subprotocol   = WebSocketHandshake.verify(response.head, key, subprotocols)
      val afterResponse = new SwitchedConnection(response.body, () => http.hasBuffered, connection)
      new WebSocket(afterResponse, client = true, subprotocol, options)
    } catch {
      case e: Throwable =>
        connection.close()
        throw e
    }
  }

  /**
   * Wraps the connection of a server after a successful [[WebSocketHandshake]].
   *
   * @param connection
   *   the connection after the response with status 101; owned by the WebSocket afterwards
   * @param subprotocol
   *   the subprotocol of the response
   * @param options
   *   limits and timeouts of the WebSocket
   * @return
   *   the open WebSocket
   */
  def server(
      connection: Connection,
      subprotocol: Option[String] = None,
      options: WebSocketOptions = WebSocketOptions()
  ): WebSocket = {
    new WebSocket(connection, client = false, subprotocol, options)
  }

  /** Most characters of a reason this library sends when it closes for a failure. */
  private val MaxReasonChars = 40
}
