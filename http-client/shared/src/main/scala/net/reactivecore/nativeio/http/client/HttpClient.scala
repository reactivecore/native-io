package net.reactivecore.nativeio.http.client

import java.io.IOException
import java.net.SocketTimeoutException
import scala.annotation.tailrec
import scala.concurrent.duration.{Deadline, FiniteDuration}

import sttp.model.Method

import net.reactivecore.nativeio.http.{HttpClientConnection, RequestHead, Response}

/**
 * Sends HTTP/1.1 requests to any number of servers over pooled connections, with TLS for `https`.
 *
 * Thread-safe; each running request has its own connection. Has to be closed.
 *
 * @param options
 *   limits and timeouts
 */
final class HttpClient(options: HttpClientOptions = HttpClientOptions()) extends AutoCloseable {
  private val pool = new ConnectionPool(options)

  /**
   * Sends `request` over a pooled connection and hands the response to `handle`; the connection goes back to the pool
   * afterwards. It is closed instead when `handle` leaves a part of the body unread.
   *
   * Waits for a connection while the limits of the client are reached. An idempotent request whose body is not a stream
   * is sent a second time, over a new connection, when a connection used before ends without a response.
   *
   * Follows up to `maxRedirects` of the options: after `303`, and after `301` or `302` to a `POST`, with a `GET`
   * without body; otherwise with the same method and body. A request to another origin leaves out `Host` and the
   * credentials. A redirect that is not followed, also one that would send a stream body a second time, is the
   * response.
   *
   * @param request
   *   the request
   * @param handle
   *   receives the final response, whatever its status; its body can be read until `handle` returns
   * @return
   *   the result of `handle`
   * @throws IllegalArgumentException
   *   when `request` is invalid
   * @throws java.net.SocketTimeoutException
   *   when the connect timeout or the request timeout passes
   * @throws java.io.IOException
   *   when the server cannot be reached, the connection fails or the response is malformed
   * @throws IllegalStateException
   *   when the client is closed
   * @throws InterruptedException
   *   when the thread is interrupted
   */
  def send[T](request: ClientRequest)(handle: Response => T): T = {
    send(request, options.requestTimeout, options.maxRedirects)(handle)
  }

  /** Sends `request` as the public `send`, with `timeout` and `maxRedirects` in place of those in the options. */
  private[nativeio] def send[T](request: ClientRequest, timeout: Option[FiniteDuration], maxRedirects: Int)(
      handle: Response => T
  ): T = {
    follow(request, timeout.map(_.fromNow), maxRedirects, handle)
  }

  /**
   * Closes all connections, also those of running requests, which fail then. A request that is still connecting fails
   * once connecting ends.
   */
  def close(): Unit = pool.close()

  /** Sends `request`, follows up to `redirectsLeft` redirects, and hands the last response to `handle`. */
  @tailrec
  private def follow[T](
      request: ClientRequest,
      deadline: Option[Deadline],
      redirectsLeft: Int,
      handle: Response => T
  ): T = {
    val origin  = Origin.of(request.uri)
    val outcome = attempt(origin, request.head, request.body, deadline, isRetry = false) { response =>
      val next = if (redirectsLeft > 0) Redirects.next(request, response) else None
      next.toLeft(handle(response))
    }
    outcome match {
      case Left(redirected) => follow(redirected, deadline, redirectsLeft - 1, handle)
      case Right(result)    => result
    }
  }

  @tailrec
  private def attempt[T](
      origin: Origin,
      head: RequestHead,
      body: RequestBody,
      deadline: Option[Deadline],
      isRetry: Boolean
  )(handle: Response => T): T = {
    val connection = pool.acquire(origin, deadline, fresh = isRetry)
    val result     =
      try {
        val response =
          try {
            Some(exchange(connection.http, head, body))
          } catch {
            case e: IOException if connection.isReused && isRepeatable(connection.http, head.method, body, e) => None
          }
        response.map(handle)
      } finally {
        pool.release(connection)
      }
    result match {
      case Some(value) => value
      case None        => attempt(origin, head, body, deadline, isRetry = true)(handle)
    }
  }

  /** Whether a request that ended with `failure` can be sent again. */
  private def isRepeatable(
      http: HttpClientConnection,
      method: Method,
      body: RequestBody,
      failure: IOException
  ): Boolean = {
    val isStream = body match {
      case _: RequestBody.Stream => true
      case _                     => false
    }
    Method.isIdempotent(method) && !isStream && !http.responseBegun && !failure.isInstanceOf[SocketTimeoutException]
  }

  /** Sends a request and reads the head of its response, also when the server stops reading the request. */
  private def exchange(http: HttpClientConnection, head: RequestHead, body: RequestBody): Response = {
    val writeFailure =
      try {
        write(http, head, body)
        None
      } catch {
        case e: IOException if http.writeFailed => Some(e)
      }
    try {
      http.readResponse()
    } catch {
      case e: IOException =>
        writeFailure.foreach(e.addSuppressed)
        throw e
    }
  }

  private def write(http: HttpClientConnection, head: RequestHead, body: RequestBody): Unit = {
    body match {
      case RequestBody.Empty            => http.writeRequest(head)
      case RequestBody.Bytes(bytes)     => http.writeRequest(head, bytes)
      case RequestBody.Stream(_, write) =>
        val writer = http.startRequest(head)
        write(writer)
        writer.finish()
    }
  }
}
