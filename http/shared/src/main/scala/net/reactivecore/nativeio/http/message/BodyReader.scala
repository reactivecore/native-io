package net.reactivecore.nativeio.http.message

import java.io.EOFException

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.HttpLimits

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
private[message] final class FixedBodyReader(input: MessageInput, bytes: Long) extends BodyReader {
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
