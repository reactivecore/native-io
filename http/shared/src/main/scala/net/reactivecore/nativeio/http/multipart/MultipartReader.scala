package net.reactivecore.nativeio.http.multipart

import java.nio.charset.StandardCharsets

import sttp.model.{Header, HeaderNames}

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.HttpException
import net.reactivecore.nativeio.http.message.HeaderLines

/**
 * Reads the parts of a multipart body one after the other, see RFC 2046. Preamble and epilogue are skipped.
 *
 * @param body
 *   the body, read only as far as the parts need
 * @param boundary
 *   the boundary of the body, as [[Multipart.boundary]] finds it
 * @throws IllegalArgumentException
 *   when `boundary` is invalid
 */
final class MultipartReader(body: ByteReader, boundary: String, limits: MultipartLimits = MultipartLimits()) {
  require(Multipart.isBoundary(boundary), s"Invalid boundary: $boundary")

  private val input = new MultipartInput(body, boundary, limits.maxHeadBytes)

  // The part whose body is read; `None` before the first and after the last
  private var current: Option[PartReader] = None

  private var parts    = 0
  private var finished = false

  /**
   * Returns the next part; skips what is left of the body of the previous one.
   *
   * @return
   *   the part, or `None` after the last
   * @throws MultipartException
   *   when the body is malformed or above `limits`
   */
  def next(): Option[PartReader] = {
    if (!finished) {
      skipToDelimiter()
      current = None
      finished = input.readDelimiter()
      if (!finished) {
        parts += 1
        if (parts > limits.maxParts) {
          throw new MultipartException(s"More than ${limits.maxParts} parts")
        }
        current = Some(new PartReader(readHeaders(), this))
      }
    }
    current
  }

  /** Reads the body of `part`, which has to be the current one. */
  private[multipart] def read(part: PartReader, target: Array[Byte], offset: Int, length: Int): Int = {
    if (!current.contains(part)) {
      throw new IllegalStateException("The part is not the current one")
    }
    input.readUntilDelimiter(target, offset, length)
  }

  private def skipToDelimiter(): Unit = {
    val scratch = new Array[Byte](MultipartReader.SkipBufferSize)
    while (input.readUntilDelimiter(scratch, 0, scratch.length) >= 0) {}
  }

  private def readHeaders(): Seq[Header] = {
    var remaining = limits.maxHeadBytes
    val headers   = Seq.newBuilder[Header]
    var line      = input.readLine()
    while (line.nonEmpty) {
      remaining -= line.length + MultipartReader.LineEndLength
      if (remaining < 0) {
        throw new MultipartException(s"Part head longer than ${limits.maxHeadBytes} bytes")
      }
      try {
        headers += HeaderLines.parse(line)
      } catch {
        case e: HttpException => throw new MultipartException(e.getMessage)
      }
      line = input.readLine()
    }
    headers.result()
  }
}

private object MultipartReader {

  /** Size of the buffer that skipped bytes are read into. */
  private val SkipBufferSize = 4096

  /** Length of CRLF. */
  private val LineEndLength = 2
}

/**
 * One part of a multipart body: its headers, and its body to read until it ends or the next part is read.
 *
 * @throws MultipartException
 *   when its `Content-Disposition` is malformed
 */
final class PartReader private[multipart] (val headers: Seq[Header], reader: MultipartReader) extends ByteReader {
  private val disposition = headers.find(_.is(HeaderNames.ContentDisposition)).fold(Map.empty[String, String]) {
    header => Multipart.parameters(header.value)
  }

  /** The name of the form field, from `Content-Disposition`. */
  def name: Option[String] = disposition.get("name").map(PartReader.utf8)

  /** The name of the file the part holds, from `Content-Disposition`. */
  def fileName: Option[String] = disposition.get("filename").map(PartReader.utf8)

  /**
   * Reads bytes of the body of the part.
   *
   * @return
   *   the count of bytes read, or -1 at its end
   * @throws MultipartException
   *   when the multipart body ends within the part
   * @throws IllegalStateException
   *   when a later part was read
   */
  def read(buffer: Array[Byte], offset: Int, length: Int): Int = reader.read(this, buffer, offset, length)
}

private object PartReader {

  /** Returns `text`, read as ISO-8859-1, decoded as UTF-8. */
  private def utf8(text: String): String = {
    new String(text.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8)
  }
}
