package net.reactivecore.nativeio.http.websocket

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.locks.ReentrantLock

import sttp.ws.{WebSocketClosed, WebSocketFrame}

/**
 * Sends sttp's frames with `writer`, one thread at a time, and tracks the fragments of a message and the close frame.
 *
 * @param end
 *   closes the connection; runs when a write fails
 */
private[websocket] final class OutgoingFrames(writer: FrameWriter, end: () => Unit) {
  // Serialises sending; guards `closeSent` and `inMessage`
  private val lock      = new ReentrantLock()
  private var closeSent = false

  // Whether a fragmented message is being sent
  private var inMessage = false

  /**
   * Sends `frame`; a data frame continues a fragmented message.
   *
   * @param closeReceived
   *   the peer's close frame, for the exception after the own one
   * @throws sttp.ws.WebSocketClosed
   *   when a close frame was sent before
   * @throws IllegalArgumentException
   *   when `frame` has reserved bits, a control frame is longer than 125 bytes, or a close code is invalid
   * @throws InterruptedException
   *   when the thread is interrupted while another thread sends
   */
  def send(frame: WebSocketFrame, closeReceived: Option[WebSocketFrame.Close]): Unit = locked {
    if (closeSent) {
      throw WebSocketClosed(closeReceived)
    }
    frame match {
      case WebSocketFrame.Text(payload, fin, rsv)   => sendData(Opcode.Text, payload.getBytes(UTF_8), fin, rsv)
      case WebSocketFrame.Binary(payload, fin, rsv) => sendData(Opcode.Binary, payload, fin, rsv)
      case WebSocketFrame.Ping(payload)             => sendControl(Opcode.Ping, payload)
      case WebSocketFrame.Pong(payload)             => sendControl(Opcode.Pong, payload)
      case WebSocketFrame.Close(code, reason)       =>
        val payload = OutgoingFrames.closePayload(code, reason)
        write(Frame(fin = true, Opcode.Close, payload))
        closeSent = true
    }
  }

  /** Answers a ping with `payload`, unless a close frame was sent; an interrupt ends the wait for another sender. */
  def pong(payload: Array[Byte]): Unit = locked {
    if (!closeSent) {
      write(Frame(fin = true, Opcode.Pong, payload))
    }
  }

  /**
   * Sends a close frame with `payload` unless one was sent; ignores a failure of the connection. An interrupt ends the
   * wait for another sender.
   */
  def closeOnce(payload: Array[Byte]): Unit = {
    try {
      locked {
        if (!closeSent) {
          closeSent = true
          write(Frame(fin = true, Opcode.Close, payload))
        }
      }
    } catch {
      case _: IOException => ()
    }
  }

  private def sendData(kind: Int, payload: Array[Byte], fin: Boolean, rsv: Option[Int]): Unit = {
    require(rsv.forall(_ == 0), "Extensions are not supported")
    write(Frame(fin, if (inMessage) Opcode.Continuation else kind, payload))
    inMessage = !fin
  }

  private def sendControl(opcode: Int, payload: Array[Byte]): Unit = {
    require(payload.length <= Frame.MaxControlPayload, s"Control frame longer than ${Frame.MaxControlPayload} bytes")
    write(Frame(fin = true, opcode, payload))
  }

  private def write(frame: Frame): Unit = {
    try {
      writer.write(frame)
    } catch {
      case e: Throwable =>
        end()
        throw e
    }
  }

  private def locked[A](body: => A): A = {
    lock.lockInterruptibly()
    try {
      body
    } finally {
      lock.unlock()
    }
  }
}

private[websocket] object OutgoingFrames {

  /**
   * Returns the payload of a close frame.
   *
   * @throws IllegalArgumentException
   *   when `code` is invalid or `reason` is longer than 123 bytes in UTF-8
   */
  def closePayload(code: Int, reason: String): Array[Byte] = {
    require(CloseCode.isValid(code), s"Invalid close code $code")
    val text = reason.getBytes(UTF_8)
    require(text.length <= Frame.MaxControlPayload - CloseCode.Bytes, "Close reason too long")
    Array((code >>> java.lang.Byte.SIZE).toByte, code.toByte) ++ text
  }
}
