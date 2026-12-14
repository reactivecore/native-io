package net.reactivecore.nativeio.http.message

import java.nio.charset.StandardCharsets

import net.reactivecore.nativeio.ByteWriter

/** Collects bytes for `target` until `flush` or until its buffer is full. */
private[http] final class MessageOutput(target: ByteWriter) extends ByteWriter {
  private val buffer = new Array[Byte](MessageOutput.BufferSize)
  private var count  = 0

  override def write(source: Array[Byte], offset: Int, length: Int): Unit = {
    if (length > buffer.length - count) {
      flush()
    }
    if (length > buffer.length) {
      target.write(source, offset, length)
    } else {
      System.arraycopy(source, offset, buffer, count, length)
      count += length
    }
  }

  /** Writes `text`, encoded as ISO-8859-1. */
  def writeText(text: String): Unit = {
    val bytes = text.getBytes(StandardCharsets.ISO_8859_1)
    write(bytes, 0, bytes.length)
  }

  /** Writes the collected bytes to the target. */
  def flush(): Unit = {
    val length = count
    count = 0
    if (length > 0) {
      target.write(buffer, 0, length)
    }
  }
}

private[http] object MessageOutput {

  /** Size of the write buffer in bytes. */
  private val BufferSize = 8 * 1024
}
