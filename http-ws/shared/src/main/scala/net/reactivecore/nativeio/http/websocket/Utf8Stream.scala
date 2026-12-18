package net.reactivecore.nativeio.http.websocket

import java.nio.{ByteBuffer, CharBuffer}
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets.UTF_8

/** Decodes UTF-8 that arrives in pieces; a character may span pieces. */
private[websocket] final class Utf8Stream {
  private val decoder =
    UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)

  // The start of a character whose rest is in the next piece
  private var pending = Array.emptyByteArray

  /**
   * Decodes the next piece.
   *
   * @param last
   *   whether the text ends with this piece
   * @return
   *   the complete characters of the piece
   * @throws WebSocketProtocolException
   *   with 1007 when the text is not valid UTF-8
   */
  def decode(piece: Array[Byte], last: Boolean): String = {
    val input  = ByteBuffer.wrap(pending ++ piece)
    val output = CharBuffer.allocate(input.remaining())
    val result = decoder.decode(input, output, last)
    if (result.isError || (last && (input.hasRemaining || decoder.flush(output).isError))) {
      throw new WebSocketProtocolException(CloseCode.InvalidPayload, "Invalid UTF-8")
    }
    pending = if (last) Array.emptyByteArray else Array.tabulate(input.remaining())(_ => input.get())
    if (last) {
      decoder.reset()
    }
    output.flip().toString
  }
}

private[websocket] object Utf8Stream {

  /**
   * Decodes complete UTF-8.
   *
   * @throws WebSocketProtocolException
   *   with 1007 when `bytes` are not valid UTF-8
   */
  def decodeAll(bytes: Array[Byte]): String = new Utf8Stream().decode(bytes, last = true)
}
