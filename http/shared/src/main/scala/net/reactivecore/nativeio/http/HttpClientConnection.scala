package net.reactivecore.nativeio.http

import java.io.{EOFException, IOException}

import scala.annotation.tailrec

import sttp.model.{HeaderNames, Method, StatusCode}

import net.reactivecore.nativeio.Connection
import net.reactivecore.nativeio.http.message._

/**
 * The client side of an HTTP/1.1 connection: writes requests and reads the response to each, in turn.
 *
 * Not thread-safe. Has to be closed, also after an exception.
 *
 * @param connection
 *   the connection to the server
 * @param limits
 *   limits for received responses
 */
final class HttpClientConnection(connection: Connection, limits: HttpLimits = HttpLimits()) extends AutoCloseable {
  private val input  = new MessageInput(connection)
  private val output = new MessageOutput(connection)

  private var state = HttpClientConnection.State.Ready

  // Method of the last request, which decides whether its response has a body
  private var method = Method.GET

  // Whether neither side has announced to close the connection after the current exchange
  private var keepsConnection = true

  // Whether the last request is sent completely; its response may arrive before
  private var requestFinished = true

  private var responseBody: Option[BodyReader] = None

  /** Whether the connection can take another request. Never blocks. */
  def isReusable: Boolean = takesRequest && !connection.isReadable

  /** Whether the messages so far allow another request. */
  private def takesRequest: Boolean = {
    val exchangeFinished = requestFinished && output.isIntact && responseBody.forall(_.isFinished)
    state == HttpClientConnection.State.Ready && keepsConnection && exchangeFinished && !input.hasBuffered
  }

  /** Whether sending a request has failed; its response may still arrive. */
  private[http] def writeFailed: Boolean = !output.isIntact

  /** Whether a response that could not be read had begun. */
  private[http] def responseBegun: Boolean = state == HttpClientConnection.State.Broken

  /** Whether received bytes wait in the buffer of the connection. */
  private[http] def hasBuffered: Boolean = input.hasBuffered

  /**
   * Writes a complete request. Adds `Content-Length` if there is a body or the method usually has one.
   *
   * @param head
   *   request line and headers, with `Host`
   * @param body
   *   the body
   * @throws IllegalArgumentException
   *   when `head` is invalid or its `Content-Length` differs from the length of `body`; nothing is sent then
   * @throws IllegalStateException
   *   when the last exchange is not finished or was the last one of the connection
   * @throws java.io.IOException
   *   when the connection fails or the server has closed it
   */
  def writeRequest(head: RequestHead, body: Array[Byte] = Array.emptyByteArray): Unit = {
    val declared = Framing.declaredLength(head)
    require(declared.forall(_ == body.length), "Content-Length differs from the length of the body")
    val expected = body.nonEmpty || HttpClientConnection.MethodsWithBody.contains(head.method)
    val writer   = start(head, BodyLength.Fixed(body.length), addsHeader = declared.isEmpty && expected)
    writer.write(body, 0, body.length)
    writer.finish()
  }

  /**
   * Starts a request whose body is written piece by piece. Without a `Content-Length` in `head`, the body is sent
   * chunked.
   *
   * @param head
   *   request line and headers, with `Host`
   * @return
   *   writes the body
   * @throws IllegalArgumentException
   *   when `head` is invalid, or has HTTP/1.0 without a `Content-Length`; nothing is sent then
   * @throws IllegalStateException
   *   when the last exchange is not finished or was the last one of the connection
   * @throws java.io.IOException
   *   when the connection fails or the server has closed it
   */
  def startRequest(head: RequestHead): BodyWriter = {
    Framing.declaredLength(head) match {
      case Some(bytes) => start(head, BodyLength.Fixed(bytes), addsHeader = false)
      case None        =>
        require(head.version == HttpVersion.Http11, "HTTP/1.0 needs a Content-Length")
        start(head, BodyLength.Chunked, addsHeader = true)
    }
  }

  /**
   * Reads the response to the last request, blocking until it arrives. Skips interim responses (1xx) except 101; after
   * that one, the body is everything the server sends in the new protocol.
   *
   * Works also after writing the request failed or stopped early: a server may answer before it reads the whole body,
   * such as with `413`.
   *
   * @return
   *   the response; its body has to be read to the end before the next request
   * @throws HttpException
   *   when the response is malformed
   * @throws java.net.SocketTimeoutException
   *   when a deadline of the connection passes; this can be called again if the response had not begun
   * @throws java.io.EOFException
   *   when the connection ends before or within the response; a failure to send the rest of the request is suppressed
   *   in it
   * @throws IllegalStateException
   *   when no response is outstanding
   */
  def readResponse(): Response = {
    if (state != HttpClientConnection.State.AwaitingResponse) {
      throw new IllegalStateException("There is no request without a response")
    }
    val writeFailure =
      try {
        output.flush()
        None
      } catch {
        case e: IOException => Some(e)
      }
    try {
      readFinalResponse()
    } catch {
      case e: IOException =>
        writeFailure.foreach(e.addSuppressed)
        throw e
    }
  }

  /** Closes the underlying connection. */
  def close(): Unit = connection.close()

  private def readFinalResponse(): Response = {
    if (input.atEnd()) {
      throw new EOFException("Connection ended before the response")
    }
    state = HttpClientConnection.State.Broken
    val head       = readFinalHead(HttpClientConnection.MaxInterimResponses)
    val length     = BodyLength.ofResponse(method, head, limits)
    val tunnel     = BodyLength.startsTunnel(method, head.status)
    val bodyLimits = if (tunnel) limits.copy(maxBodyBytes = None) else limits
    val body       = BodyReader(input, length, bodyLimits)
    responseBody = Some(body)
    keepsConnection &&= length != BodyLength.UntilEnd && Framing.keepsConnection(head, head.version)
    state = HttpClientConnection.State.Ready
    new Response(head, body)
  }

  private def start(head: RequestHead, length: BodyLength, addsHeader: Boolean): BodyWriter = {
    if (!takesRequest) {
      throw new IllegalStateException("The connection cannot take another request")
    }
    if (connection.isReadable) {
      throw new IOException("The server closed the connection or sent bytes before the request")
    }
    require(head.headers(HeaderNames.Host).size == 1, "A request needs one Host header")
    val framing = if (addsHeader) Framing.header(length) else None
    val text    = HeadWriter.renderRequest(head.copy(headers = head.headers ++ framing))
    state = HttpClientConnection.State.AwaitingResponse
    method = head.method
    keepsConnection = Framing.keepsConnection(head, head.version)
    requestFinished = false
    output.writeText(text)
    new MessageBodyWriter(output, Some(length), () => requestFinished = true)
  }

  @tailrec
  private def readFinalHead(remainingInterim: Int): ResponseHead = {
    val head = HeadReader.readResponse(input, limits)
    if (!head.status.isInformational || head.status == StatusCode.SwitchingProtocols) {
      head
    } else if (remainingInterim == 0) {
      throw new HttpException(StatusCode.BadRequest, "Too many interim responses")
    } else {
      readFinalHead(remainingInterim - 1)
    }
  }
}

private object HttpClientConnection {

  enum State {
    case Ready, AwaitingResponse, Broken
  }

  /** Most interim responses before a final one. */
  private val MaxInterimResponses = 100

  /** Methods whose requests carry a `Content-Length` even without a body. */
  private val MethodsWithBody = Set(Method.POST, Method.PUT, Method.PATCH)
}
