package net.reactivecore.nativeio.http.websocket

import sttp.ws.WebSocketFrame

/**
 * Turns received frames into sttp's frames, and checks what spans frames: the order of fragments, the size of messages,
 * UTF-8 and close frames.
 *
 * @param maxMessage
 *   most bytes of a message, all of its fragments together
 */
private[websocket] final class IncomingFrames(maxMessage: Int) {
  // The opcode of the fragmented message being received
  private var message: Option[Int] = None

  // Bytes of the current message so far
  private var messageBytes = 0L

  private val text = new Utf8Stream()

  /**
   * Returns `frame` as sttp's frame.
   *
   * @throws WebSocketProtocolException
   *   when the frame breaks the protocol, or its message is longer than `maxMessage`
   */
  def accept(frame: Frame): WebSocketFrame = {
    frame.opcode match {
      case Opcode.Close        => close(frame.payload)
      case Opcode.Ping         => WebSocketFrame.Ping(frame.payload)
      case Opcode.Pong         => WebSocketFrame.Pong(frame.payload)
      case Opcode.Continuation =>
        val kind = message.getOrElse(violation("A continuation frame without a message"))
        data(kind, frame)
      case kind                =>
        if (message.isDefined) {
          violation("A new message within a fragmented one")
        }
        messageBytes = 0
        data(kind, frame)
    }
  }

  private def data(kind: Int, frame: Frame): WebSocketFrame = {
    messageBytes += frame.payload.length
    if (messageBytes > maxMessage) {
      throw new WebSocketProtocolException(CloseCode.TooBig, s"Message longer than $maxMessage bytes")
    }
    message = if (frame.fin) None else Some(kind)
    if (kind == Opcode.Text) {
      WebSocketFrame.Text(text.decode(frame.payload, last = frame.fin), frame.fin, None)
    } else {
      WebSocketFrame.Binary(frame.payload, frame.fin, None)
    }
  }

  /** Reads the code and reason of a close frame; 1005 when it has none. */
  private def close(payload: Array[Byte]): WebSocketFrame.Close = {
    if (payload.isEmpty) {
      WebSocketFrame.Close(CloseCode.NoStatus, "")
    } else if (payload.length < CloseCode.Bytes) {
      violation("A close frame with a partial code")
    } else {
      val code = ((payload(0) & 0xff) << java.lang.Byte.SIZE) | (payload(1) & 0xff)
      if (!CloseCode.isValid(code)) {
        violation(s"Invalid close code $code")
      }
      WebSocketFrame.Close(code, Utf8Stream.decodeAll(payload.drop(CloseCode.Bytes)))
    }
  }

  private def violation(message: String): Nothing = {
    throw new WebSocketProtocolException(CloseCode.ProtocolError, message)
  }
}
