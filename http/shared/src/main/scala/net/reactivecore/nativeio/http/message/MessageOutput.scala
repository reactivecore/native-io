package net.reactivecore.nativeio.http.message

import java.io.IOException
import java.nio.charset.StandardCharsets

import net.reactivecore.nativeio.ByteWriter

/** Collects bytes for `target` until `flush` or until its buffer is full. Refuses every write after a failed one. */
private[http] final class MessageOutput(target: ByteWriter) extends ByteWriter {
  private val buffer = new Array[Byte](MessageOutput.BufferSize)
  private var count  = 0

  // Whether a write to the target is running or has failed
  private var broken = false

  override def write(source: Array[Byte], offset: Int, length: Int): Unit = {
    checkIntact()
    if (length > buffer.length - count) {
      flush()
    }
    if (length > buffer.length) {
      send(source, offset, length)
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

  /** Whether no write to the target has failed. */
  def isIntact: Boolean = !broken

  /** Writes the collected bytes to the target. */
  def flush(): Unit = {
    checkIntact()
    if (count > 0) {
      send(buffer, 0, count)
      count = 0
    }
  }

  private def send(source: Array[Byte], offset: Int, length: Int): Unit = {
    broken = true
    target.write(source, offset, length)
    broken = false
  }

  private def checkIntact(): Unit = {
    if (broken) {
      throw new IOException("Writing to the connection failed before")
    }
  }
}

private[http] object MessageOutput {

  /** Size of the write buffer in bytes. */
  private val BufferSize = 8 * 1024
}
