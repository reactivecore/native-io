package net.reactivecore.nativeio.http.multipart

import java.nio.charset.StandardCharsets

import net.reactivecore.nativeio.ByteReader

/**
 * The bytes of a multipart body, read up to delimiters and as lines.
 *
 * @param maxLine
 *   most bytes of a line, without its CRLF
 */
private[multipart] final class MultipartInput(source: ByteReader, boundary: String, maxLine: Int) {
  private val delimiter = s"\r\n--$boundary".getBytes(StandardCharsets.ISO_8859_1)

  // The bytes from `position` until `end` are received, but not read; start with the CRLF of the first delimiter
  private val buffer   = new Array[Byte](math.max(MultipartInput.BufferSize, math.max(maxLine, delimiter.length) * 2))
  private var position = 0
  private var end      = MultipartInput.LineEnd.length
  MultipartInput.LineEnd.copyToArray(buffer)

  /**
   * Reads bytes before the next delimiter.
   *
   * @return
   *   the count of bytes read, or -1 at the delimiter, which stays unread
   * @throws MultipartException
   *   when the body ends before the delimiter
   */
  def readUntilDelimiter(target: Array[Byte], offset: Int, length: Int): Int = {
    var result = 0
    while (result == 0 && length > 0) {
      val found     = indexOf(delimiter)
      val available = if (found >= 0) found - position else end - position - delimiter.length + 1
      if (found == position) {
        result = -1
      } else if (available > 0) {
        result = math.min(available, length)
        System.arraycopy(buffer, position, target, offset, result)
        position += result
      } else if (!fill()) {
        throw new MultipartException("The body ends within a part")
      }
    }
    result
  }

  /**
   * Reads the delimiter at the current position, where [[readUntilDelimiter]] stopped, and what ends its line.
   *
   * @return
   *   whether it closes the body
   * @throws MultipartException
   *   when the line is malformed or the body ends within it
   */
  def readDelimiter(): Boolean = {
    if (!available(delimiter.length + MultipartInput.LineEnd.length)) {
      throw new MultipartException("The body ends within a delimiter line")
    }
    position += delimiter.length
    val closes = buffer(position) == '-' && buffer(position + 1) == '-'
    if (closes) {
      position += 2
    } else if (!readLine().forall(char => char == ' ' || char == '\t')) {
      throw new MultipartException("Malformed delimiter line")
    }
    closes
  }

  /**
   * Reads a line ending in CRLF.
   *
   * @return
   *   the line without CRLF, decoded as ISO-8859-1
   * @throws MultipartException
   *   when the line is longer than `maxLine` or the body ends within it
   */
  def readLine(): String = {
    var found = indexOf(MultipartInput.LineEnd)
    while (found < 0) {
      if (end - position > maxLine + 1) {
        throw new MultipartException(s"Line longer than $maxLine bytes")
      }
      if (!fill()) {
        throw new MultipartException("The body ends within a line")
      }
      found = indexOf(MultipartInput.LineEnd)
    }
    if (found - position > maxLine) {
      throw new MultipartException(s"Line longer than $maxLine bytes")
    }
    val line  = new String(buffer, position, found - position, StandardCharsets.ISO_8859_1)
    position = found + MultipartInput.LineEnd.length
    line
  }

  /** Returns the index of `bytes` in the unread bytes, or -1. */
  private def indexOf(bytes: Array[Byte]): Int = {
    val last  = end - bytes.length
    var index = position
    while (index <= last && !matchesAt(bytes, index)) {
      index += 1
    }
    if (index <= last) index else -1
  }

  private def matchesAt(bytes: Array[Byte], index: Int): Boolean = {
    var offset = 0
    while (offset < bytes.length && buffer(index + offset) == bytes(offset)) {
      offset += 1
    }
    offset == bytes.length
  }

  /** Waits until `count` unread bytes are received; `false` if the body ends before. */
  private def available(count: Int): Boolean = {
    while (end - position < count && fill()) {}
    end - position >= count
  }

  /** Moves the unread bytes to the start and receives more; `false` at the end of the body. */
  private def fill(): Boolean = {
    System.arraycopy(buffer, position, buffer, 0, end - position)
    end -= position
    position = 0
    val count = source.read(buffer, end, buffer.length - end)
    if (count > 0) {
      end += count
    }
    count > 0
  }
}

private object MultipartInput {

  /** Size of the read buffer in bytes, at least. */
  private val BufferSize = 16 * 1024

  private val LineEnd = "\r\n".getBytes(StandardCharsets.ISO_8859_1)
}
