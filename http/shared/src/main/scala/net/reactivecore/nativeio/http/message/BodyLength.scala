package net.reactivecore.nativeio.http.message

import sttp.model.{HasHeaders, HeaderNames, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, HttpLimits, HttpVersion, RequestHead, ResponseHead}

/** How the end of a body is found, see [[https://www.rfc-editor.org/rfc/rfc9112#section-6.3 RFC 9112, 6.3]]. */
private[http] enum BodyLength {
  case Fixed(bytes: Long)
  case Chunked
  case UntilEnd
}

private[http] object BodyLength {

  /** Returns the body length of a received request; throws [[HttpException]] if it is ambiguous or refused. */
  def ofRequest(head: RequestHead, limits: HttpLimits): BodyLength = {
    declared(head, head.version, limits).getOrElse(Fixed(0))
  }

  /** Returns the body length of a received response to `method`; throws [[HttpException]] as `ofRequest`. */
  def ofResponse(method: Method, head: ResponseHead, limits: HttpLimits): BodyLength = {
    if (startsTunnel(method, head.status)) {
      UntilEnd
    } else if (isBodiless(method, head.status)) {
      Fixed(0)
    } else {
      declared(head, head.version, limits).getOrElse(UntilEnd)
    }
  }

  /** Whether a response never has a body, whatever its headers say. */
  def isBodiless(method: Method, status: StatusCode): Boolean = {
    method == Method.HEAD || status.isInformational || status == StatusCode.NoContent ||
    status == StatusCode.NotModified
  }

  /** Whether another protocol follows the response. */
  def startsTunnel(method: Method, status: StatusCode): Boolean = {
    status == StatusCode.SwitchingProtocols || (method == Method.CONNECT && status.isSuccess)
  }

  /** Returns the value of `Content-Length`, if any, or a description of what is wrong with it. */
  def contentLength(message: HasHeaders): Either[String, Option[Long]] = {
    message.headers(HeaderNames.ContentLength) match {
      case Seq()                                                                          => Right(None)
      case Seq(value) if Syntax.isDigits(value) && value.length <= MaxContentLengthDigits => Right(Some(value.toLong))
      case Seq(_)                                                                         => Left("Malformed Content-Length")
      case _                                                                              => Left("Several Content-Length headers")
    }
  }

  private def declared(message: HasHeaders, version: HttpVersion, limits: HttpLimits): Option[BodyLength] = {
    val codings = message.headers(HeaderNames.TransferEncoding)
    val length  = contentLength(message).fold(refuse, identity)
    if (codings.isEmpty) {
      length.map { bytes =>
        checkLimit(bytes, limits)
        Fixed(bytes)
      }
    } else {
      if (length.isDefined || version == HttpVersion.Http10) {
        refuse("Transfer-Encoding together with Content-Length or HTTP/1.0")
      }
      checkCodings(Syntax.listElements(codings))
      Some(Chunked)
    }
  }

  /** Throws when a body of `bytes` exceeds the limit. */
  def checkLimit(bytes: Long, limits: HttpLimits): Unit = {
    if (limits.maxBodyBytes.exists(bytes > _)) {
      throw new HttpException(StatusCode.PayloadTooLarge, s"Body longer than ${limits.maxBodyBytes.mkString} bytes")
    }
  }

  private def checkCodings(codings: Seq[String]): Unit = {
    if (codings.indexOf(ChunkedCoding) != codings.size - 1) {
      refuse("The last transfer coding is not chunked")
    }
    if (codings.size > 1) {
      throw new HttpException(StatusCode.NotImplemented, "Unsupported transfer coding")
    }
  }

  private def refuse(message: String): Nothing = throw new HttpException(StatusCode.BadRequest, message)

  /** The only supported transfer coding. */
  val ChunkedCoding = "chunked"

  /** Most digits that always fit into a `Long`. */
  private val MaxContentLengthDigits = 18
}
