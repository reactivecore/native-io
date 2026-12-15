package net.reactivecore.nativeio.http.message

import java.io.EOFException

import sttp.model.StatusCode

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.HttpException

/** Reads lines and bytes from `source`, keeping what it received beyond them. */
private[http] final class MessageInput(source: ByteReader) extends ByteReader {
  // The bytes from `position` until `end` are received, but not read
  private val buffer   = new Array[Byte](MessageInput.BufferSize)
  private var position = 0
  private var end      = 0

  // The received part of the current line
  private val line    = new StringBuilder()
  private var afterCr = false

  /** Whether received bytes wait to be read. */
  def hasBuffered: Boolean = position < end

  /** Waits for the next byte without consuming it; `true` at the end of the stream. */
  def atEnd(): Boolean = !hasBuffered && !fill()

  /**
   * Reads a line that ends with CRLF. After an `InterruptedException` or a `SocketTimeoutException`, the next call goes
   * on with the same line.
   *
   * @param limit
   *   most characters of the line
   * @param tooLong
   *   status of the exception for a longer line
   * @return
   *   the line without CRLF, decoded as ISO-8859-1
   * @throws HttpException
   *   when the line is too long or contains a CR or LF elsewhere
   * @throws EOFException
   *   when the stream ends within the line
   */
  def readLine(limit: Int, tooLong: StatusCode): String = {
    var complete = false
    while (!complete) {
      nextChar() match {
        case '\n' if afterCr => complete = true
        case _ if afterCr    => throw new HttpException(StatusCode.BadRequest, "CR without LF")
        case '\r'            => afterCr = true
        case '\n'            => throw new HttpException(StatusCode.BadRequest, "LF without CR")
        case char            =>
          if (line.length >= limit) {
            throw new HttpException(tooLong, s"Line longer than $limit bytes")
          }
          line.append(char)
      }
    }
    val result   = line.toString
    line.clear()
    afterCr = false
    result
  }

  override def read(target: Array[Byte], offset: Int, length: Int): Int = {
    if (length == 0) {
      0
    } else if (!hasBuffered) {
      source.read(target, offset, length)
    } else {
      val count = math.min(length, end - position)
      System.arraycopy(buffer, position, target, offset, count)
      position += count
      count
    }
  }

  private def nextChar(): Char = {
    if (atEnd()) {
      throw new EOFException("Connection ended within a message")
    }
    position += 1
    (buffer(position - 1) & 0xff).toChar
  }

  /** Replaces the consumed buffer; `false` at the end of the stream. */
  private def fill(): Boolean = {
    val count = source.read(buffer, 0, buffer.length)
    position = 0
    end = math.max(count, 0)
    count > 0
  }
}

private[http] object MessageInput {

  /** Size of the read buffer in bytes. */
  private val BufferSize = 8 * 1024
}
