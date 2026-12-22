package net.reactivecore.nativeio.sttpclient

import java.io.{ByteArrayInputStream, InputStream}
import scala.util.Using

import sttp.client4._
import sttp.model.{Header, HeaderNames, Part}

import net.reactivecore.nativeio.ByteWriter
import net.reactivecore.nativeio.http.client.RequestBody
import net.reactivecore.nativeio.http.multipart.{Multipart, MultipartWriter}

/** Converts the request bodies of sttp. */
private object RequestBodies {

  /** Bytes copied from a stream at once. */
  private val BufferSize = 8192

  /**
   * Returns `body` and the headers to send with it: `headers` without the `Content-Length`, which the client adds, and
   * with the boundary of a multipart body.
   *
   * @throws UnsupportedOperationException
   *   for a body of a streaming library
   */
  def convert(body: GenericRequestBody[?], headers: Seq[Header]): (Seq[Header], RequestBody) = {
    val unsized = headers.filterNot(_.is(HeaderNames.ContentLength))
    body match {
      case NoBody                      => (unsized, RequestBody.Empty)
      case multipart: MultipartBody[?] =>
        val (boundary, typed) = Multipart.withBoundary(unsized)
        val repeatable        = !multipart.parts.exists(_.body.isInstanceOf[InputStreamBody])
        (typed, RequestBody.Stream(None, writeParts(multipart.parts, boundary, _), isRepeatable = repeatable))
      case InputStreamBody(stream, _)  =>
        val declared = headers.find(_.is(HeaderNames.ContentLength)).flatMap(_.value.toLongOption)
        (unsized, RequestBody.Stream(declared, copy(stream, _)))
      case FileBody(file, _)           =>
        (unsized, RequestBody.Stream(Some(file.size), writer => copy(file.openStream(), writer), isRepeatable = true))
      case other                       => (unsized, RequestBody.Bytes(bytes(other)))
    }
  }

  private def writeParts(parts: Seq[Part[BodyPart[?]]], boundary: String, writer: ByteWriter): Unit = {
    val multipart = new MultipartWriter(writer, boundary)
    parts.foreach { part =>
      val disposition = Header(HeaderNames.ContentDisposition, part.contentDispositionHeaderValue)
      val others      = part.headers.filterNot(_.is(HeaderNames.ContentDisposition))
      copy(open(part.body), multipart.startPart(disposition +: others))
    }
    multipart.finish()
  }

  private def open(body: BodyPart[?]): InputStream = {
    body match {
      case InputStreamBody(stream, _) => stream
      case FileBody(file, _)          => file.openStream()
      case other                      => new ByteArrayInputStream(bytes(other))
    }
  }

  /** Returns the bytes of a body held in memory. */
  private def bytes(body: GenericRequestBody[?]): Array[Byte] = {
    body match {
      case StringBody(text, encoding, _) => text.getBytes(encoding)
      case ByteArrayBody(array, _)       => array
      case ByteBufferBody(buffer, _)     =>
        val array = new Array[Byte](buffer.remaining())
        buffer.duplicate().get(array)
        array
      case other                         => throw new UnsupportedOperationException(s"Unsupported body: ${other.show}")
    }
  }

  /** Copies `stream` to `writer` and closes it. */
  private def copy(stream: InputStream, writer: ByteWriter): Unit = {
    Using.resource(stream) { opened =>
      val buffer = new Array[Byte](BufferSize)
      var count  = opened.read(buffer)
      while (count >= 0) {
        writer.write(buffer, 0, count)
        count = opened.read(buffer)
      }
    }
  }
}
