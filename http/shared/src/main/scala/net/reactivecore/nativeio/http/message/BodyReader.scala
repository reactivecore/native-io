package net.reactivecore.nativeio.http.message

import java.io.{EOFException, IOException}

import sttp.model.StatusCode

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.{HttpException, HttpLimits}

/** Reads the body of one message, up to its end. */
private[http] trait BodyReader extends ByteReader {

  /** Whether the body was read completely. */
  def isFinished: Boolean
}

private[http] object BodyReader {

  /** Returns the reader for a body of the given length. */
  def apply(input: MessageInput, length: BodyLength, limits: HttpLimits): BodyReader = length match {
    case BodyLength.Fixed(bytes) => new FixedBodyReader(input, bytes)
    case BodyLength.Chunked      => new ChunkedBodyReader(input, limits)
    case BodyLength.UntilEnd     => new RemainingBodyReader(input, limits)
  }
}

/** Reads `bytes` bytes. */
private final class FixedBodyReader(input: MessageInput, bytes: Long) extends BodyReader {
  private var remaining = bytes

  def isFinished: Boolean = remaining == 0

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (length == 0) {
      0
    } else if (isFinished) {
      -1
    } else {
      val count = input.read(buffer, offset, math.min(length.toLong, remaining).toInt)
      if (count < 0) {
        throw new EOFException(s"Connection ended $remaining bytes before the end of the body")
      }
      remaining -= count
      count
    }
  }
}

/** Reads until the end of the connection. */
private final class RemainingBodyReader(input: MessageInput, limits: HttpLimits) extends BodyReader {
  private var finished = false
  private var total    = 0L

  def isFinished: Boolean = finished

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    val count = input.read(buffer, offset, length)
    finished = count < 0
    total += math.max(count, 0)
    BodyLength.checkLimit(total, limits)
    count
  }
}

/** Reads chunks, checking and dropping their extensions and the trailers. */
private final class ChunkedBodyReader(input: MessageInput, limits: HttpLimits) extends BodyReader {
  private var chunk: BodyReader = new FixedBodyReader(input, 0)
  private var total             = 0L
  private var state             = ChunkedBodyReader.State.BeforeFirstChunk

  def isFinished: Boolean = state == ChunkedBodyReader.State.Finished

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (length == 0) {
      0
    } else {
      if (chunk.isFinished && !isFinished) {
        startChunk()
      }
      chunk.read(buffer, offset, length)
    }
  }

  private def startChunk(): Unit = {
    if (state == ChunkedBodyReader.State.Broken) {
      throw new IOException("Reading the body failed before")
    }
    val first = state == ChunkedBodyReader.State.BeforeFirstChunk
    state = ChunkedBodyReader.State.Broken
    if (!first) {
      input.readLine(0, StatusCode.BadRequest)
    }
    val size  = readSize()
    total += size
    BodyLength.checkLimit(total, limits)
    if (size == 0) {
      HeadReader.readHeaders(input, limits)
      state = ChunkedBodyReader.State.Finished
    } else {
      chunk = new FixedBodyReader(input, size)
      state = ChunkedBodyReader.State.InChunks
    }
  }

  private def readSize(): Long = {
    val line              = input.readLine(ChunkedBodyReader.MaxSizeLine, StatusCode.BadRequest)
    val (size, extension) = line.span(Syntax.isHexDigit)
    val valid             = size.nonEmpty && size.length <= ChunkedBodyReader.MaxSizeDigits
    if (!valid || !isExtension(extension)) {
      throw new HttpException(StatusCode.BadRequest, "Malformed chunk size")
    }
    java.lang.Long.parseLong(size, 16)
  }

  /** Whether `text` is empty or starts with `;` and a name. */
  private def isExtension(text: String): Boolean = {
    text.isEmpty || (text.startsWith(";") && Syntax.isToken(text.slice(1, 2)) && Syntax.isFieldValue(text))
  }
}

private object ChunkedBodyReader {

  enum State {
    case BeforeFirstChunk, InChunks, Finished, Broken
  }

  /** Most characters of a line with a chunk size and its extensions. */
  private val MaxSizeLine = 1024

  /** Most digits of a chunk size. */
  private val MaxSizeDigits = 12
}
