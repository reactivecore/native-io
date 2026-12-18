package net.reactivecore.nativeio.http.server

import java.net.InetSocketAddress
import scala.concurrent.duration.FiniteDuration

import sttp.model.StatusCode

import net.reactivecore.nativeio.http.RequestHead

/**
 * Receives what happens in an [[HttpServer]]; called by many threads at once. Methods must not throw.
 *
 * Failures of the network, such as a client that resets its connection, are not reported.
 */
trait HttpServerEvents {

  /**
   * Reports that accepting a connection failed, such as when the process has no file descriptors left. Prints the stack
   * trace by default.
   *
   * @param failure
   *   what went wrong
   */
  def acceptFailed(failure: Throwable): Unit = failure.printStackTrace()

  /**
   * Reports a connection closed right after it was accepted while the server serves the most connections it may.
   *
   * @param client
   *   address of the client
   */
  def connectionRejected(client: InetSocketAddress): Unit = ()

  /**
   * Reports a failure of a handler, or an unexpected one of the server. Prints client, request and stack trace by
   * default.
   *
   * @param client
   *   address of the client
   * @param request
   *   the request being answered; `None` when the failure came before one was read
   * @param failure
   *   what went wrong
   */
  def failed(client: InetSocketAddress, request: Option[RequestHead], failure: Throwable): Unit = {
    System.err.println(s"Serving $client failed${request.fold("")(head => s" at $head")}")
    failure.printStackTrace()
  }

  /**
   * Reports a request refused while it was read, such as one too large or malformed.
   *
   * @param client
   *   address of the client
   * @param status
   *   the status the request was answered with
   */
  def requestRefused(client: InetSocketAddress, status: StatusCode): Unit = ()

  /**
   * Reports a complete response to a request, whatever its status.
   *
   * @param client
   *   address of the client
   * @param request
   *   the request
   * @param status
   *   the status of the response
   * @param duration
   *   time from the end of the request head until the response was complete
   */
  def requestHandled(
      client: InetSocketAddress,
      request: RequestHead,
      status: StatusCode,
      duration: FiniteDuration
  ): Unit = ()

  /**
   * Reports a connection ended by one of the timeouts of [[HttpServerOptions]].
   *
   * @param client
   *   address of the client
   * @param request
   *   the request whose body or response timed out; `None` for an idle connection or a slow request head
   * @param phase
   *   the timeout that passed
   */
  def timedOut(client: InetSocketAddress, request: Option[RequestHead], phase: TimeoutPhase): Unit = ()
}

/** The default [[HttpServerEvents]]: prints the stack traces of failures. */
object HttpServerEvents extends HttpServerEvents

/** The part of a connection that a timeout of [[HttpServerOptions]] limits. */
enum TimeoutPhase {

  /** Waiting for the next request. */
  case Idle

  /** Reading a request head. */
  case Head

  /** Reading a request body. */
  case Body

  /** Writing a response. */
  case Response
}
