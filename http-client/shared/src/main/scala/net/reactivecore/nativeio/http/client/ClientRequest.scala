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
      case stream: RequestBody.Stream if !headers.exists(_.is(HeaderNames.ContentLength)) =>
        stream.length.map(Header.contentLength)
      case _                                                                              => None
    }
    RequestHead(method, target, host.toList ++ headers ++ length)
  }
}

/** The body of a [[ClientRequest]]. */
sealed trait RequestBody {

  /**
   * Whether the body can be sent a second time, after a redirect or a connection that ended without a response.
   */
  def isRepeatable: Boolean
}

/** The kinds of [[RequestBody]]. */
object RequestBody {

  /** No body. */
  case object Empty extends RequestBody {
    def isRepeatable: Boolean = true
  }

  /**
   * A body in memory.
   *
   * @param bytes
   *   the body
   */
  final case class Bytes(bytes: Array[Byte]) extends RequestBody {
    def isRepeatable: Boolean = true
  }

  /**
   * A body written piece by piece.
   *
   * @param length
   *   the number of bytes `write` writes; `None` sends the body chunked
   * @param write
   *   writes the body to its argument
   * @param isRepeatable
   *   whether `write` writes the same body again on a second call; only then is the body sent a second time
   */
  final case class Stream(length: Option[Long], write: ByteWriter => Unit, isRepeatable: Boolean = false)
      extends RequestBody
}
