package net.reactivecore.nativeio.http.message

import java.util.Objects

import sttp.model.Header

import net.reactivecore.nativeio.http.BodyWriter

/**
 * Writes a body to `output`.
 *
 * @param bodyLength
 *   how the peer finds the end of the body; `None` drops the body
 * @param onFinish
 *   runs once the message is complete, before its last bytes are flushed
 */
private[http] final class MessageBodyWriter(
    output: MessageOutput,
    bodyLength: Option[BodyLength],
    onFinish: () => Unit
) extends BodyWriter {
  private var total    = 0L
  private var finished = false

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    if (finished) {
      throw new IllegalStateException("The message is finished")
    }
    bodyLength.foreach {
      case BodyLength.Fixed(bytes) =>
        require(length <= bytes - total, s"Body longer than its Content-Length of $bytes")
        output.write(buffer, offset, length)
      case BodyLength.Chunked      => writeChunk(buffer, offset, length)
      case BodyLength.UntilEnd     => output.write(buffer, offset, length)
    }
    total += length
  }

  def flush(): Unit = output.flush()

  def finish(trailers: Seq[Header]): Unit = {
    if (!finished) {
      bodyLength.foreach {
        case BodyLength.Fixed(bytes) if total < bytes =>
          throw new IllegalStateException(s"Body has $total bytes, but a Content-Length of $bytes")
        case BodyLength.Chunked                       => HeadWriter.writeLastChunk(output, trailers)
        case _                                        => ()
      }
      finished = true
      onFinish()
      output.flush()
    }
  }

  private def writeChunk(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    if (length > 0) {
      output.writeText(s"${length.toHexString}\r\n")
      output.write(buffer, offset, length)
      output.writeText("\r\n")
    }
  }
}
