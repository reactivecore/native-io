package net.reactivecore.nativeio.http.client

import sttp.model.{Header, HeaderNames, Method, Uri}

import net.reactivecore.nativeio.ByteWriter
import net.reactivecore.nativeio.http.{Heads, RequestHead}

/**
 * A request of an [[HttpClient]].
 *
 * @param method
 *   the method; case-sensitive
 * @param uri
 *   an absolute `http` or `https` URI; its user info and fragment are not sent
 * @param headers
 *   the headers in their order; `Host` and the length of the body are added when missing
 * @param body
 *   the body
 */
final case class ClientRequest(
    method: Method,
    uri: Uri,
    headers: Seq[Header] = Nil,
    body: RequestBody = RequestBody.Empty
) {

  /** Returns method, URI and headers, without user info and with the values of sensitive headers masked. */
  override def toString: String = {
    val shown = uri.copy(authority = uri.authority.map(_.copy(userInfo = None)))
    s"${method.method} $shown${Heads.render(headers)}"
  }

  /** Returns the request line and the headers as sent, except for the framing of the body. */
  private[client] def head: RequestHead = {
    val pathAndQuery = uri.copy(scheme = None, authority = None, fragmentSegment = None).toString
    val target       = if (pathAndQuery.startsWith("/")) pathAndQuery else s"/$pathAndQuery"
    val host         =
      if (headers.exists(_.is(HeaderNames.Host))) None else Some(Header(HeaderNames.Host, Origin.hostHeader(uri)))
    val length       = body match {
      case RequestBody.Stream(Some(bytes), _, _) if !headers.exists(_.is(HeaderNames.ContentLength)) =>
        Some(Header.contentLength(bytes))
      case _                                                                                         => None
    }
    RequestHead(method, target, host.toList ++ headers ++ length)
  }
}

/** The body of a [[ClientRequest]]. */
enum RequestBody {

  /** No body. */
  case Empty

  /**
   * A body in memory.
   *
   * @param bytes
   *   the body
   */
  case Bytes(bytes: Array[Byte])

  /**
   * A body written piece by piece.
   *
   * @param length
   *   the number of bytes `write` writes; `None` sends the body chunked
   * @param write
   *   writes the body to its argument
   * @param repeatable
   *   whether `write` writes the same body again on a second call; only then is the body sent a second time, after a
   *   redirect or a connection that ended without a response
   */
  case Stream(length: Option[Long], write: ByteWriter => Unit, repeatable: Boolean = false)

  /** Whether the body can be sent a second time. */
  private[client] def isRepeatable: Boolean = {
    this match {
      case Stream(_, _, repeatable) => repeatable
      case _                        => true
    }
  }
}
