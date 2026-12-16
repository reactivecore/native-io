package net.reactivecore.nativeio.tapir

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.{Files, StandardCopyOption}
import scala.util.Using
import scala.util.control.NonFatal

import ox.Chunk
import ox.flow.Flow
import sttp.capabilities.StreamMaxLengthExceededException
import sttp.shared.Identity
import sttp.tapir.{FileRange, InputStreamRange, RawBodyType, TapirFile}
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.interpreter.{RawValue, RequestBody}

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.http.Request

/**
 * Reads request bodies for tapir: as text, bytes, streams, flows or files; multipart is not supported yet.
 *
 * @param createFile
 *   creates the file a file body is written to
 * @param deleteFile
 *   deletes such a file when writing it fails
 */
private[tapir] final class TapirRequestBody(createFile: ServerRequest => TapirFile, deleteFile: TapirFile => Unit)
    extends RequestBody[Identity, OxStreams] {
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
      case RawBodyType.FileBody             =>
        val file = createFile(serverRequest)
        try {
          Using.resource(stream)(Files.copy(_, file.toPath, StandardCopyOption.REPLACE_EXISTING))
        } catch {
          case NonFatal(e) =>
            deleteFile(file)
            throw e
        }
        RawValue(FileRange(file), Seq(FileRange(file)))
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
