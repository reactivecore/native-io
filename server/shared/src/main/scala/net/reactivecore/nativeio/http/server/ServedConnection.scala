package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec
import scala.concurrent.duration._

import ox.{forkUnsupervised, raceResult, unsupervised}
import sttp.model.StatusCode

import net.reactivecore.nativeio.{ByteReader, TcpConnection}
import net.reactivecore.nativeio.http.{HttpException, HttpServerConnection, Request, RequestHead, ResponseHead}
import net.reactivecore.nativeio.http.HttpServerConnection.State

/** Serves the requests of one connection, in turn. */
private[server] final class ServedConnection(
    connection: TcpConnection,
    options: HttpServerOptions,
    handler: HttpHandler,
    stopping: () => Boolean
) {
  import ServedConnection.Phase

  private val http   = new HttpServerConnection(connection, options.limits)
  private val events = options.events
  private val client = connection.remoteAddress
  private val info   = ConnectionInfo(local = connection.localAddress, remote = client)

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
      if (awaitRequest() && phase.compareAndSet(Phase.Idle, Phase.Busy)) {
        if (receive().exists(answer) && http.isReusable) {
          serveFrom(Phase.Busy)
        }
      }
    }
  }

  /** Waits for the next request, skipping the rest of the previous body; returns whether one begins. */
  private def awaitRequest(): Boolean = {
    try {
      http.awaitRequest()
    } catch {
      case _: SocketTimeoutException =>
        events.timedOut(client, None, if (http.isBodyRead) TimeoutPhase.Idle else TimeoutPhase.Body)
        false
    }
  }

  /** Reads the next request; answers a refused one and returns `None` then. */
  private def receive(): Option[Request] = {
    connection.readDeadline = Some(options.headTimeout.fromNow)
    connection.writeDeadline = options.responseTimeout.map(_.fromNow)
    try {
      val request = http.readRequest()
      connection.readDeadline = options.bodyTimeout.map(_.fromNow)
      connection.writeDeadline = options.responseTimeout.map(_.fromNow)
      request
    } catch {
      case e: HttpException          =>
        events.requestRefused(client, e.status)
        refuse(new ServedResponse(http, stopping), e.status)
        None
      case _: SocketTimeoutException =>
        events.timedOut(client, None, TimeoutPhase.Head)
        refuse(new ServedResponse(http, stopping), StatusCode.RequestTimeout)
        None
    }
  }

  /**
   * Lets the handler answer `request`, interrupting it when the client disconnects after the `disconnectWatchDelay`.
   *
   * @return
   *   whether the connection can serve another request
   * @throws ClientDisconnected
   *   when the client disconnected before the handler returned
   */
  private def answer(request: Request): Boolean = {
    val started          = System.nanoTime()
    val head             = request.head
    val response         = new ServedResponse(http, stopping)
    val bodyFailures     = new FailureRecorder()
    val body: ByteReader = (buffer: Array[Byte], offset: Int, length: Int) => {
      bodyFailures.record(request.body.read(buffer, offset, length))
    }
    val watcher          = new DisconnectWatcher(connection, http)
    val failure          = handle(new Request(head, watcher.watched(body)), response, watcher)
    failure match {
      case Some(e) if bodyFailures.threw(e)       => failReading(head, response, e)
      case Some(e) if response.failures.threw(e)  => failWriting(head, response, e)
      case Some(e)                                => fail(head, response, e)
      case None if http.state == State.Responding =>
        fail(head, response, new IllegalStateException(s"The handler did not finish the response to ${head.target}"))
      case None if canRespond                     =>
        fail(head, response, new IllegalStateException(s"The handler returned without a response to ${head.target}"))
      case None                                   => ()
    }
    val answered         = http.state == State.AwaitingRequest
    if (answered) {
      response.status.foreach { status =>
        events.requestHandled(client, head, status, (System.nanoTime() - started).nanos)
      }
    }
    answered
  }

  /**
   * Runs the handler; once it runs longer than the `disconnectWatchDelay`, a disconnect of the client interrupts it.
   *
   * @return
   *   the failure of the handler, also a fatal one
   * @throws ClientDisconnected
   *   when the client disconnected before the handler returned
   */
  private def handle(request: Request, response: ResponseSender, watcher: DisconnectWatcher): Option[Throwable] = {
    unsupervised {
      val done     = new CountDownLatch(1)
      val handling = forkUnsupervised {
        try {
          callHandler(request, response)
        } finally {
          done.countDown()
        }
      }
      if (done.await(options.disconnectWatchDelay.toNanos, TimeUnit.NANOSECONDS)) {
        handling.join()
      } else {
        raceResult(handling.join(), watcher.watch())
      }
    }
  }

  /** Runs the handler; returns its failure, also a fatal one. */
  private def callHandler(request: Request, response: ResponseSender): Option[Throwable] = {
    try {
      handler.handle(info, request, response)
      None
    } catch {
      case e: InterruptedException => throw e
      case e: Throwable            => Some(e)
    }
  }

  /**
   * Answers a failure of reading the request body: a refused body with its status, a timeout with `408`.
   *
   * @throws java.io.IOException
   *   the failure, when the connection failed
   */
  private def failReading(request: RequestHead, response: ResponseSender, failure: Throwable): Unit = {
    failure match {
      case e: HttpException          =>
        events.requestRefused(client, e.status)
        refuse(response, e.status)
      case _: SocketTimeoutException =>
        events.timedOut(client, Some(request), TimeoutPhase.Body)
        refuse(response, StatusCode.RequestTimeout)
      case e: IOException            => throw e
      case e                         => fail(request, response, e)
    }
  }

  /**
   * Answers a failure of writing the response.
   *
   * @throws java.io.IOException
   *   the failure, when the connection failed
   */
  private def failWriting(request: RequestHead, response: ResponseSender, failure: Throwable): Unit = {
    failure match {
      case _: SocketTimeoutException =>
        events.timedOut(client, Some(request), TimeoutPhase.Response)
        refuse(response, StatusCode.RequestTimeout)
      case e: IOException            => throw e
      case e                         => fail(request, response, e)
    }
  }

  /** Reports a failure of the handler and answers with `500` if no response was started. */
  private def fail(request: RequestHead, response: ResponseSender, failure: Throwable): Unit = {
    events.failed(client, Some(request), failure)
    if (canRespond) {
      response.write(ResponseHead(StatusCode.InternalServerError))
    }
  }

  /** Answers with `status` and ends the connection; a failure to send is ignored. */
  private def refuse(response: ResponseSender, status: StatusCode): Unit = {
    if (canRespond) {
      http.closeAfterResponse()
      try {
        response.write(ResponseHead(status))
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
