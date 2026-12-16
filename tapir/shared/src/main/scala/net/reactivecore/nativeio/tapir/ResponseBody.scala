package net.reactivecore.nativeio.tapir

import java.io.{EOFException, FileInputStream, InputStream}
import java.nio.charset.Charset
import scala.util.{Failure, Success, Try, Using}
import scala.util.control.NonFatal

import ox.Chunk
import ox.flow.Flow
import sttp.model.{HasHeaders, Header, HeaderNames, StatusCode}
import sttp.shared.Identity
import sttp.tapir.{CodecFormat, RangeValue, RawBodyType, WebSocketBodyOutput}
import sttp.tapir.server.interpreter.{BodyListener, ToResponseBody}

import net.reactivecore.nativeio.http.{BodyWriter, ResponseHead}
import net.reactivecore.nativeio.http.server.ResponseSender

/**
 * The body of a response.
 *
 * @param send
 *   sends the complete response with the given head
 */
private[tapir] final case class ResponseBody(send: (ResponseHead, ResponseSender) => Unit)

private[tapir] object ResponseBody {

  /** Bytes copied from a stream at once. */
  val BufferSize: Int = 8192

  /** Returns a body of `bytes`, sent as a complete response. */
  def of(bytes: Array[Byte]): ResponseBody = ResponseBody((head, sender) => sender.write(head, bytes))

  /** Returns a streamed body that copies `stream`, at most `limit` bytes, and closes it. */
  def of(stream: InputStream, limit: Option[Long]): ResponseBody = streamed(limit) { writer =>
    Using.resource(stream) { source =>
      copy(source, limit.getOrElse(Long.MaxValue), writer)
    }
  }

  /**
   * Returns a streamed body of the bytes in `range` of what `open` returns; opened when sent, before the head.
   *
   * @throws java.io.EOFException
   *   when sent and the stream ends before the start of `range`
   */
  def of(open: () => InputStream, range: Option[RangeValue]): ResponseBody = {
    val bounds = range.flatMap(_.startAndEnd)
    ResponseBody((head, sender) => {
      val stream = open()
      try {
        skipFully(stream, bounds.fold(0L)(_._1))
      } catch {
        case NonFatal(e) =>
          stream.close()
          throw e
      }
      of(stream, bounds.map { case (start, end) => end - start }).send(head, sender)
    })
  }

  /** Returns a streamed body that runs `flow` and sends each chunk to the client as it is emitted. */
  def of(flow: Flow[Chunk[Byte]]): ResponseBody = streamed(None) { writer =>
    flow.runForeach(chunk => {
      val bytes = chunk.toArray
      writer.write(bytes, 0, bytes.length)
      writer.flush()
    })
  }

  /**
   * Returns a body written piece by piece by `write`, which may still read the request body; `length` is declared when
   * known and the status allows a body.
   */
  private def streamed(length: Option[Long])(write: BodyWriter => Unit): ResponseBody = {
    ResponseBody((head, sender) => {
      val declared = length.filter(_ => declaresLength(head)).map(Header.contentLength)
      val writer   = sender.start(head.copy(headers = head.headers ++ declared))
      write(writer)
      writer.finish()
    })
  }

  /** Whether `head` gets a `Content-Length` of its body: it has none yet and its status allows a body. */
  private def declaresLength(head: ResponseHead): Boolean = {
    head.header(HeaderNames.ContentLength).isEmpty && head.status != StatusCode.NoContent &&
    head.status != StatusCode.NotModified
  }

  private def skipFully(stream: InputStream, count: Long): Unit = {
    var left = count
    while (left > 0) {
      val skipped = stream.skip(left)
      if (skipped > 0) {
        left -= skipped
      } else if (stream.read() >= 0) {
        left -= 1
      } else {
        throw new EOFException(s"The stream ended $left bytes before the start of the range")
      }
    }
  }

  private def copy(stream: InputStream, limit: Long, writer: BodyWriter): Unit = {
    val buffer = new Array[Byte](BufferSize)
    var left   = limit
    var count  = 0
    while (left > 0 && count >= 0) {
      count = stream.read(buffer, 0, math.min(buffer.length.toLong, left).toInt)
      if (count > 0) {
        writer.write(buffer, 0, count)
        left -= count
      }
    }
  }
}

/** Turns tapir's response values into [[ResponseBody]]; multipart and WebSockets are not supported yet. */
private[tapir] final class TapirToResponseBody extends ToResponseBody[ResponseBody, OxStreams] {
  val streams: OxStreams = OxStreams

  def fromRawValue[R](value: R, headers: HasHeaders, format: CodecFormat, bodyType: RawBodyType[R]): ResponseBody = {
    bodyType match {
      case RawBodyType.StringBody(charset)  => ResponseBody.of(value.getBytes(charset))
      case RawBodyType.ByteArrayBody        => ResponseBody.of(value)
      case RawBodyType.ByteBufferBody       =>
        val source = value.duplicate()
        val bytes  = new Array[Byte](source.remaining())
        source.get(bytes)
        ResponseBody.of(bytes)
      case RawBodyType.InputStreamBody      => ResponseBody.of(value, None)
      case RawBodyType.InputStreamRangeBody => ResponseBody.of(value.inputStream, value.range)
      case RawBodyType.FileBody             => ResponseBody.of(() => new FileInputStream(value.file), value.range)
      case _: RawBodyType.MultipartBody     => throw new UnsupportedOperationException("Multipart bodies are not supported")
    }
  }

  def fromStreamValue(
      value: Flow[Chunk[Byte]],
      headers: HasHeaders,
      format: CodecFormat,
      charset: Option[Charset]
  ): ResponseBody = {
    ResponseBody.of(value)
  }

  def fromWebSocketPipe[REQ, RESP](
      pipe: streams.Pipe[REQ, RESP],
      output: WebSocketBodyOutput[streams.Pipe[REQ, RESP], REQ, RESP, ?, OxStreams]
  ): ResponseBody = {
    throw new UnsupportedOperationException("WebSockets are not supported")
  }
}

/** Tells tapir when a [[ResponseBody]] is written. */
private[tapir] object TapirBodyListener extends BodyListener[Identity, ResponseBody] {

  def onComplete(body: ResponseBody)(callback: Try[Unit] => Unit): ResponseBody = {
    ResponseBody((head, sender) => {
      try {
        body.send(head, sender)
      } catch {
        case NonFatal(e) =>
          try {
            callback(Failure(e))
          } catch {
            case NonFatal(other) => e.addSuppressed(other)
          }
          throw e
      }
      callback(Success(()))
    })
  }
}
