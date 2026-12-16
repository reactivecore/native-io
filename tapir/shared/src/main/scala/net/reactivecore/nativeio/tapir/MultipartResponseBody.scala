package net.reactivecore.nativeio.tapir

import sttp.model.{Header, HeaderNames, MediaType}
import sttp.tapir.{RawBodyType, RawPart}

import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.multipart.{Multipart, MultipartWriter}

/** Multipart response bodies for tapir. */
private[tapir] object MultipartResponseBody {

  /**
   * Returns a streamed body of the parts `bodyType` declares, the others are left out; the `Content-Type` of the head
   * gets a new boundary unless it has one.
   */
  def apply(parts: Seq[RawPart], bodyType: RawBodyType.MultipartBody): ResponseBody = {
    ResponseBody((head, sender) => {
      val (boundary, withBoundary) = withBoundaryOf(head)
      val body                     = ResponseBody.streamed(None) { writer =>
        val multipart = new MultipartWriter(writer, boundary)
        parts.foreach { part =>
          bodyType.partType(part.name).foreach { partType =>
            content(part.body, partType).copyTo(multipart.startPart(headers(part)))
          }
        }
        multipart.finish()
      }
      body.send(withBoundary, sender)
    })
  }

  /** Returns the boundary of `head`, and `head` with it in its `Content-Type`. */
  private def withBoundaryOf(head: ResponseHead): (String, ResponseHead) = {
    val declared = head.header(HeaderNames.ContentType)
    declared.flatMap(Multipart.boundary) match {
      case Some(boundary) => (boundary, head)
      case None           =>
        val boundary   = Multipart.newBoundary()
        val mediaType  = declared.flatMap(MediaType.parse(_).toOption).getOrElse(MediaType.MultipartFormData)
        val parameters = mediaType.otherParameters.filterNot(_._1.equalsIgnoreCase("boundary"))
        val typed      = mediaType.copy(otherParameters = parameters + ("boundary" -> boundary))
        val headers    = head.headers.filterNot(_.is(HeaderNames.ContentType)) :+ Header.contentType(typed)
        (boundary, head.copy(headers = headers))
    }
  }

  /** The `Content-Disposition` and the other headers of `part`. */
  private def headers(part: RawPart): Seq[Header] = {
    Header(HeaderNames.ContentDisposition, part.contentDispositionHeaderValue) +:
      part.headers.filterNot(_.is(HeaderNames.ContentDisposition))
  }

  private def content[R](body: Any, bodyType: RawBodyType[R]): RawContent = RawContent(body.asInstanceOf[R], bodyType)
}
