package net.reactivecore.nativeio.http.message

import java.io.IOException
import java.net.SocketTimeoutException

import sttp.model.StatusCode

import net.reactivecore.nativeio.http.{HttpException, HttpLimits}

/**
 * Reads chunks, checking and dropping their extensions and the trailers.
 *
 * Reading goes on where it was after an `InterruptedException` or a `SocketTimeoutException`, and fails for good after
 * any other exception.
 */
private[message] final class ChunkedBodyReader(input: MessageInput, limits: HttpLimits) extends BodyReader {
  import ChunkedBodyReader._

  private val trailers = new HeaderLines(input, limits.maxHeadBytes)

  // Data of the current chunk, and the part to read once it is finished
  private var chunk: BodyReader = new FixedBodyReader(input, 0)
  private var next: Part        = Part.Size

  // Sizes of all chunks and lengths of all extensions so far
  private var total           = 0L
  private var extensionsTotal = 0L

  def isFinished: Boolean = next == Part.Nothing

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (next == Part.Broken) {
      throw new IOException("Reading the body failed before")
    }
    try {
      while (length > 0 && chunk.isFinished && !isFinished) {
        readFraming()
      }
      chunk.read(buffer, offset, length)
    } catch {
      case e: SocketTimeoutException =>
        throw e
      case e: IOException            =>
        next = Part.Broken
        throw e
    }
  }

  private def readFraming(): Unit = next match {
    case Part.DataEnd               =>
      input.readLine(0, StatusCode.BadRequest)
      next = Part.Size
    case Part.Size                  =>
      val size = parseSize(input.readLine(MaxSizeLine, StatusCode.BadRequest))
      next = if (size == 0) Part.Trailer else Part.DataEnd
      chunk = new FixedBodyReader(input, size)
    case Part.Trailer               =>
      if (trailers.next().isEmpty) {
        next = Part.Nothing
      }
    case Part.Nothing | Part.Broken => ()
  }

  private def parseSize(line: String): Long = {
    val (digits, extensions) = line.span(Syntax.isHexDigit)
    if (digits.isEmpty || digits.length > MaxSizeDigits || !areExtensions(extensions)) {
      throw new HttpException(StatusCode.BadRequest, "Malformed chunk size")
    }
    val size                 = java.lang.Long.parseLong(digits, 16)
    total += size
    BodyLength.checkLimit(total, limits)
    extensionsTotal += extensions.length
    if (extensionsTotal > total + limits.maxHeadBytes) {
      throw new HttpException(StatusCode.BadRequest, "Chunk extensions longer than the body")
    }
    size
  }

  /** Whether `text` is empty or starts with `;` and a name. */
  private def areExtensions(text: String): Boolean = {
    text.isEmpty || (text.startsWith(";") && Syntax.isToken(text.slice(1, 2)) && Syntax.isFieldValue(text))
  }
}

private object ChunkedBodyReader {

  /** What follows the current chunk's data. */
  enum Part {
    case DataEnd, Size, Trailer, Nothing, Broken
  }

  /** Most characters of a line with a chunk size and its extensions. */
  private val MaxSizeLine = 1024

  /** Most digits of a chunk size. */
  private val MaxSizeDigits = 12
}
