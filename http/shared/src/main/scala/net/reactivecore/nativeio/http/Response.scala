package net.reactivecore.nativeio.http

import sttp.model.{HasHeaders, Header, StatusCode}

import net.reactivecore.nativeio.ByteReader

/**
 * A received response.
 *
 * @param head
 *   status and headers
 * @param body
 *   reads the body from the connection; at its end immediately if there is none
 */
final class Response(val head: ResponseHead, val body: ByteReader) {

  /** Returns the head, as [[ResponseHead.toString]] renders it. */
  override def toString: String = head.toString
}

/**
 * Status and headers of a response.
 *
 * @param status
 *   the status code
 * @param headers
 *   the headers in their order
 * @param version
 *   the version of the sender
 */
case class ResponseHead(
    status: StatusCode,
    headers: Seq[Header] = Nil,
    version: HttpVersion = HttpVersion.Http11
) extends HasHeaders {

  /** Returns the status line and the headers, with the values of sensitive headers such as `Set-Cookie` masked. */
  override def toString: String = s"${version.text} ${status.code}${Heads.render(headers)}"
}

/** Renders the headers of a head for its `toString`. */
private object Heads {

  /** Returns ` [name: value, …]` with sensitive values masked, or nothing without headers. */
  def render(headers: Seq[Header]): String = {
    if (headers.isEmpty) "" else headers.map(_.toStringSafe()).mkString(" [", ", ", "]")
  }
}
