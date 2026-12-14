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
final class Response(val head: ResponseHead, val body: ByteReader)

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
) extends HasHeaders
