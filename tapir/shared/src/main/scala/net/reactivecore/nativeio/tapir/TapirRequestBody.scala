package net.reactivecore.nativeio.tapir

import java.io.InputStream
import java.nio.ByteBuffer

import ox.Chunk
import ox.flow.Flow
import sttp.capabilities.StreamMaxLengthExceededException
import sttp.shared.Identity
import sttp.tapir.{InputStreamRange, RawBodyType}
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.interpreter.{RawValue, RequestBody}

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.Request

/** Reads request bodies for tapir: as text, bytes, streams or flows; files and multipart are not supported yet. */
private[tapir] final class TapirRequestBody extends RequestBody[Identity, OxStreams] {
  val streams: OxStreams = OxStreams

  def toRaw[R](serverRequest: ServerRequest, bodyType: RawBodyType[R], maxBytes: Option[Long]): RawValue[R] = {
    def stream: InputStream = TapirRequestBody.stream(serverRequest, maxBytes)
    def bytes: Array[Byte]  = stream.readAllBytes()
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

  def toStream(serverRequest: ServerRequest, maxBytes: Option[Long]): Flow[Chunk[Byte]] = {
    Flow.fromInputStream(TapirRequestBody.stream(serverRequest, maxBytes))
  }
}

private[tapir] object TapirRequestBody {

  /** Returns the body of `serverRequest` as a stream of at most `maxBytes`. */
  private def stream(serverRequest: ServerRequest, maxBytes: Option[Long]): InputStream = {
    new BodyInputStream(serverRequest.underlying.asInstanceOf[Request].body, maxBytes)
  }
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
