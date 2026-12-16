package net.reactivecore.nativeio.http.multipart

import java.nio.charset.StandardCharsets

import sttp.model.Header

import net.reactivecore.nativeio.ByteWriter

/**
 * Writes the parts of a multipart body, see RFC 2046. Header values are written as UTF-8.
 *
 * @param output
 *   receives the body
 * @param boundary
 *   the boundary of the body, for example from [[Multipart.newBoundary]]
 * @throws IllegalArgumentException
 *   when `boundary` is invalid
 */
final class MultipartWriter(output: ByteWriter, boundary: String) {
  require(Multipart.isBoundary(boundary), s"Invalid boundary: $boundary")

  private var parts    = 0
  private var finished = false

  /**
   * Starts the next part; the previous one ends with it.
   *
   * @param headers
   *   the headers of the part, for example from [[Multipart.formData]]
   * @return
   *   writes the body of the part
   * @throws IllegalArgumentException
   *   when a header contains control characters such as CR or LF; nothing is written then
   * @throws IllegalStateException
   *   when the body is finished
   */
  def startPart(headers: Seq[Header]): ByteWriter = {
    checkOpen()
    headers.foreach { header =>
      require(isText(header.name) && isText(header.value), s"Control characters in header ${header.name}")
    }
    val lines = headers.map(header => s"${header.name}: ${header.value}\r\n").mkString
    write(s"${separator}--$boundary\r\n$lines\r\n")
    parts += 1
    output
  }

  /**
   * Ends the last part and the body.
   *
   * @throws IllegalStateException
   *   when the body is finished
   */
  def finish(): Unit = {
    checkOpen()
    write(s"${separator}--$boundary--\r\n")
    finished = true
  }

  /** The CRLF that ends the body of the previous part, if any. */
  private def separator: String = if (parts > 0) "\r\n" else ""

  private def checkOpen(): Unit = {
    if (finished) {
      throw new IllegalStateException("The multipart body is finished")
    }
  }

  private def isText(text: String): Boolean = !text.exists(char => (char < ' ' && char != '\t') || char == 0x7f)

  private def write(text: String): Unit = {
    val bytes = text.getBytes(StandardCharsets.UTF_8)
    output.write(bytes, 0, bytes.length)
  }
}
