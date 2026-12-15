package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec
import scala.util.control.NonFatal

import ox.raceResult
import sttp.model.StatusCode

import net.reactivecore.nativeio.TcpConnection
import net.reactivecore.nativeio.http.{HttpException, HttpServerConnection, Request, ResponseHead}
import net.reactivecore.nativeio.http.HttpServerConnection.State

/** Serves the requests of one connection, in turn. */
private[server] final class ServedConnection(
    connection: TcpConnection,
    options: HttpServerOptions,
    handler: HttpHandler,
    stopping: () => Boolean
) {
  import ServedConnection.Phase

  private val http = new HttpServerConnection(connection, options.limits)

  // Idle while waiting for a request, Closed once a stopping server closed it then
  private val phase = new AtomicReference(Phase.Idle)

  /** Serves requests until the connection ends; closes it afterwards. */
  def run(): Unit = {
    try {
      serveFrom(Phase.Idle)
    } catch {
      case _: IOException => ()
    } finally {
      connection.close()
    }
  }

  /** Closes the connection if it waits for a request. */
  def closeIfIdle(): Unit = {
    if (phase.compareAndSet(Phase.Idle, Phase.Closed)) {
      connection.close()
    }
  }

  @tailrec
  private def serveFrom(current: Phase): Unit = {
    if (phase.compareAndSet(current, Phase.Idle) && !stopping()) {
      connection.readDeadline = Some(options.idleTimeout.fromNow)
      if (http.awaitRequest() && phase.compareAndSet(Phase.Idle, Phase.Busy)) {
        if (receive().exists(answer) && http.isReusable) {
          serveFrom(Phase.Busy)
        }
      }
    }
  }

  /** Reads the next request; answers a refused one and returns `None` then. */
  private def receive(): Option[Request] = {
    connection.readDeadline = Some(options.headTimeout.fromNow)
    connection.writeDeadline = options.responseTimeout.map(_.fromNow)
    try {
      val request = http.readRequest()
      connection.readDeadline = options.bodyTimeout.map(_.fromNow)
      request
    } catch {
      case e: HttpException          =>
        refuse(e.status)
        None
      case _: SocketTimeoutException =>
        refuse(StatusCode.RequestTimeout)
        None
    }
  }

  /**
   * Lets the handler answer `request`, interrupting it when the client disconnects.
   *
   * @return
   *   whether the connection can serve another request
   * @throws ClientDisconnected
   *   when the client disconnected before the handler returned
   */
  private def answer(request: Request): Boolean = {
    val watcher = new DisconnectWatcher(connection, http)
    val watched = new Request(request.head, watcher.watched(request.body))
    val failure = raceResult(handle(watched), watcher.watch())
    failure match {
      case Some(_: SocketTimeoutException) => refuse(StatusCode.RequestTimeout)
      case Some(e)                         => fail(e)
      case None if canRespond              =>
        fail(new IllegalStateException(s"The handler returned without a response to ${request.head.target}"))
      case None                            => ()
    }
    http.state == State.AwaitingRequest
  }

  /** Runs the handler; returns its failure. */
  private def handle(request: Request): Option[Throwable] = {
    try {
      handler.handle(request, new ResponseSender(http, stopping))
      None
    } catch {
      case e: InterruptedException => throw e
      case NonFatal(e)             => Some(e)
    }
  }

  /** Reports a failure of the handler and answers with `500` if no response was started. */
  private def fail(failure: Throwable): Unit = {
    options.onError(failure)
    if (canRespond) {
      http.writeResponse(ResponseHead(StatusCode.InternalServerError))
    }
  }

  /** Answers with `status` and ends the connection; a failure to send is ignored. */
  private def refuse(status: StatusCode): Unit = {
    if (canRespond) {
      http.closeAfterResponse()
      try {
        http.writeResponse(ResponseHead(status))
      } catch {
        case _: IOException => ()
      }
    }
  }

  /** Whether a response to the current request can still be started. */
  private def canRespond: Boolean = http.state == State.AwaitingResponse
}

private object ServedConnection {

  /** Whether a connection waits for a request. */
  enum Phase {
    case Idle, Busy, Closed
  }
}
