package net.reactivecore.nativeio.http.client

import scala.util.Try

import sttp.model.{Header, HeaderNames, Method, StatusCode, Uri}

import net.reactivecore.nativeio.http.Response

/** Turns redirect responses into the requests that follow them. */
private[client] object Redirects {

  /** Statuses that redirect with the target in `Location`. */
  private val Statuses = Set(
    StatusCode.MovedPermanently,
    StatusCode.Found,
    StatusCode.SeeOther,
    StatusCode.TemporaryRedirect,
    StatusCode.PermanentRedirect
  )

  /** Statuses after which the methods of [[RedirectRules.toGet]] turn into a `GET`. */
  private val PostToGet = Set(StatusCode.MovedPermanently, StatusCode.Found)

  /** Headers that describe the body; dropped along with it. */
  private val BodyHeaders = Seq(
    HeaderNames.ContentLength,
    HeaderNames.ContentType,
    HeaderNames.ContentEncoding,
    HeaderNames.ContentLanguage,
    HeaderNames.ContentLocation,
    HeaderNames.TransferEncoding
  )

  /**
   * Returns the request that follows `response` to `request`.
   *
   * @param toGet
   *   the methods that a `301` or `302` turns into a `GET`
   * @return
   *   the next request, or `None` when `response` is no redirect, has no valid `Location` to a host over `http` or
   *   `https`, or would need to send a stream body a second time
   */
  def next(request: ClientRequest, response: Response, toGet: Set[Method]): Option[ClientRequest] = {
    val status = response.head.status
    for {
      location <- response.head.header(HeaderNames.Location)
      if Statuses(status)
      parsed   <- Uri.parse(location).toOption
      target   <- Try(request.uri.resolve(parsed)).toOption
      if target.scheme.exists(scheme => scheme == "http" || scheme == "https") && target.host.exists(_.nonEmpty)
      moved    <- if (becomesGet(request.method, status, toGet)) Some(asGet(request)) else repeated(request)
    } yield {
      val headers = if (Origin.of(target) == Origin.of(request.uri)) moved.headers else crossOrigin(moved.headers)
      moved.copy(uri = target, headers = headers)
    }
  }

  private def becomesGet(method: Method, status: StatusCode, toGet: Set[Method]): Boolean = {
    method != Method.HEAD && (status == StatusCode.SeeOther || PostToGet(status) && toGet(method))
  }

  /** Returns `request` as a `GET` without body. */
  private def asGet(request: ClientRequest): ClientRequest = {
    val headers = request.headers.filterNot(header => BodyHeaders.exists(header.is))
    ClientRequest(Method.GET, request.uri, headers, RequestBody.Empty)
  }

  /** Returns `request` unchanged when its body can be sent again. */
  private def repeated(request: ClientRequest): Option[ClientRequest] = {
    request.body match {
      case _: RequestBody.Stream => None
      case _                     => Some(request)
    }
  }

  /** Drops `Host` and the credentials from `headers`. */
  private def crossOrigin(headers: Seq[Header]): Seq[Header] = {
    headers.filterNot(header => header.is(HeaderNames.Host) || HeaderNames.isSensitive(header.name))
  }
}
