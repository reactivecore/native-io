package net.reactivecore.nativeio.http.server

import java.net.InetSocketAddress

import net.reactivecore.nativeio.http.{BodyWriter, Request, ResponseHead}

/** Answers the requests of an [[HttpServer]]; called by many threads at once. */
trait HttpHandler {

  /**
   * Answers one request. Runs on its own virtual thread, which is interrupted when the client disconnects after the
   * request body was read to its end, or when the server stops.
   *
   * An exception before the response is sent, or returning without one, answers with `500 Internal Server Error`; an
   * exception after the response has started closes the connection.
   *
   * @param connection
   *   the connection the request arrived on
   * @param request
   *   the request; its body can be read until the response is started
   * @param response
   *   sends the response
   */
  def handle(connection: ConnectionInfo, request: Request, response: ResponseSender): Unit
}

/**
 * The connection a request arrived on.
 *
 * @param local
 *   the address of the server's end
 * @param remote
 *   the address of the client
 */
final case class ConnectionInfo(local: InetSocketAddress, remote: InetSocketAddress)

/** Sends the one response to a request. */
trait ResponseSender {

  /**
   * Sends a complete response.
   *
   * @param head
   *   status and headers
   * @param body
   *   the body; dropped for `HEAD` requests and for the statuses 204 and 304
   * @throws IllegalArgumentException
   *   when `head` is invalid or its `Content-Length` differs from the length of `body`; nothing is sent then
   * @throws IllegalStateException
   *   when a response was started before
   */
  def write(head: ResponseHead, body: Array[Byte] = Array.emptyByteArray): Unit

  /**
   * Starts a response whose body is written piece by piece. Without a `Content-Length` in `head`, the body is sent
   * chunked, or until the end of the connection to a client with HTTP/1.0. A client waiting for `100 Continue` gets it
   * first; the request body stays readable while the response is written.
   *
   * @param head
   *   status and headers
   * @return
   *   writes the body; has to be finished
   * @throws IllegalArgumentException
   *   when `head` is invalid; nothing is sent then
   * @throws IllegalStateException
   *   when a response was started before
   */
  def start(head: ResponseHead): BodyWriter
}
