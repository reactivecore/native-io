package net.reactivecore.nativeio.tapir

import java.io.{ByteArrayOutputStream, InputStream}
import java.nio.ByteBuffer

import sttp.capabilities.{StreamMaxLengthExceededException, Streams}
import sttp.shared.Identity
import sttp.tapir.{InputStreamRange, RawBodyType}
import sttp.tapir.capabilities.NoStreams
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.interpreter.{RawValue, RequestBody}

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.Request

/** Reads request bodies for tapir: as text, bytes or streams; files and multipart are not supported yet. */
private[tapir] final class TapirRequestBody extends RequestBody[Identity, NoStreams] {
  val streams: Streams[NoStreams] = NoStreams

  def toRaw[R](serverRequest: ServerRequest, bodyType: RawBodyType[R], maxBytes: Option[Long]): RawValue[R] = {
    val body                = serverRequest.underlying.asInstanceOf[Request].body
    def stream: InputStream = new BodyInputStream(body, maxBytes)
    def bytes: Array[Byte]  = readAll(stream)
    bodyType match {
      case RawBodyType.StringBody(charset)  =>
        RawValue(new String(bytes, RequestBody.requestCharset(serverRequest).getOrElse(charset)))
      case RawBodyType.ByteArrayBody        => RawValue(bytes)
      case RawBodyType.ByteBufferBody       => RawValue(ByteBuffer.wrap(bytes))
      case RawBodyType.InputStreamBody      => RawValue(stream)
      case RawBodyType.InputStreamRangeBody => RawValue(InputStreamRange(() => stream))
      case RawBodyType.FileBody             => throw new UnsupportedOperationException("File bodies are not supported")
      case _: RawBodyType.MultipartBody     => throw new UnsupportedOperationException("Multipart bodies are not supported")
    }
  }

  def toStream(serverRequest: ServerRequest, maxBytes: Option[Long]): streams.BinaryStream = {
    throw new UnsupportedOperationException("Streaming bodies are not supported")
  }

  private def readAll(stream: InputStream): Array[Byte] = {
    val output = new ByteArrayOutputStream()
    val buffer = new Array[Byte](TapirRequestBody.BufferSize)
    var count  = stream.read(buffer, 0, buffer.length)
    while (count >= 0) {
      output.write(buffer, 0, count)
      count = stream.read(buffer, 0, buffer.length)
    }
    output.toByteArray
  }
}

private[tapir] object TapirRequestBody {

  /** Bytes read from a request body at once. */
  val BufferSize: Int = 8192
}

/**
 * A request body as an `InputStream`.
 *
 * @param maxBytes
 *   the most bytes to read; more fail with `StreamMaxLengthExceededException`
 */
private[tapir] final class BodyInputStream(body: ByteReader, maxBytes: Option[Long]) extends InputStream {
  private var total = 0L

  override def read(): Int = {
    val single = new Array[Byte](1)
    if (read(single, 0, 1) < 0) -1 else single(0) & 0xff
  }

  override def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    val count = body.read(buffer, offset, length)
    if (count > 0) {
      total += count
      maxBytes.filter(total > _).foreach { max =>
        throw StreamMaxLengthExceededException(max)
      }
    }
    count
  }
}
