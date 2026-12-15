package net.reactivecore.nativeio.http

import sttp.model.{HasHeaders, Header, Method}

import net.reactivecore.nativeio.ByteReader

/**
 * A received request.
 *
 * @param head
 *   request line and headers
 * @param body
 *   reads the body from the connection; at its end immediately if there is none
 */
final class Request(val head: RequestHead, val body: ByteReader) {

  /** Returns the head, as [[RequestHead.toString]] renders it. */
  override def toString: String = head.toString
}

/**
 * Request line and headers of a request.
 *
 * @param method
 *   the method; case-sensitive
 * @param target
 *   the encoded request target, such as `/path?query`
 * @param headers
 *   the headers in their order
 * @param version
 *   the version of the sender
 */
case class RequestHead(
    method: Method,
    target: String,
    headers: Seq[Header] = Nil,
    version: HttpVersion = HttpVersion.Http11
) extends HasHeaders {

  /** Returns the request line and the headers, with the values of sensitive headers such as `Authorization` masked. */
  override def toString: String = s"${method.method} $target ${version.text}${Heads.render(headers)}"
}
