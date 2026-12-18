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
import net.reactivecore.nativeio.http.{HttpException, HttpServerConnection, Request}
import net.reactivecore.nativeio.http.HttpServerConnection.State

/** Serves the requests of one connection, in turn. */
private[server] final class ServedConnection(
    connection: TcpConnection,
    options: HttpServerOptions,
    handler: HttpHandler,
    stopping: () => Boolean
) {
  import ServedConnection.Phase

  private val http    = new HttpServerConnection(connection, options.limits)
  private val events  = options.events
  private val client  = connection.remoteAddress
  private val info    = ConnectionInfo(local = connection.localAddress, remote = client)
  private val answers = new FailureAnswers(http, events, client)

  // Idle while waiting for a request, Closed once a stopping server closed it then, Switched after a switch of protocols
  private val phase = new AtomicReference(Phase.Idle)

  // The handler's thread once it switched protocols
  @volatile private var switchedHandler: Option[Thread] = None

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

  /** Closes the connection if it waits for a request; interrupts the handler if it switched protocols. */
  def stopIfIdle(): Unit = {
    if (phase.compareAndSet(Phase.Idle, Phase.Closed)) {
      connection.close()
    } else if (phase.get == Phase.Switched) {
      switchedHandler.foreach(_.interrupt())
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
        answers.refuse(new ServedResponse(http, stopping), e.status)
        None
      case _: SocketTimeoutException =>
        events.timedOut(client, None, TimeoutPhase.Head)
        answers.refuse(new ServedResponse(http, stopping), StatusCode.RequestTimeout)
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
    val bodyFailures     = new FailureRecorder()
    val body: ByteReader = (buffer: Array[Byte], offset: Int, length: Int) => {
      bodyFailures.record(request.body.read(buffer, offset, length))
    }
    val watcher          = new DisconnectWatcher(connection, http)
    val response         = new ServedResponse(http, stopping, switching(watcher))
    val failure          = handle(new Request(head, watcher.watched(body)), response, watcher)
    failure match {
      case Some(e) if bodyFailures.threw(e)       => answers.failReading(head, response, e)
      case Some(e) if response.failures.threw(e)  => answers.failWriting(head, response, e)
      case Some(e)                                => answers.fail(head, response, e)
      case None if http.state == State.Responding =>
        val unfinished = new IllegalStateException(s"The handler did not finish the response to ${head.target}")
        answers.fail(head, response, unfinished)
      case None if answers.canRespond             =>
        val missing = new IllegalStateException(s"The handler returned without a response to ${head.target}")
        answers.fail(head, response, missing)
      case None                                   => ()
    }
    val answered         = http.state == State.AwaitingRequest
    if (answered || http.state == State.Switched) {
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

  /** Runs the handler; returns its failure, also a fatal one. An interrupt after a switch of protocols ends it. */
  private def callHandler(request: Request, response: ResponseSender): Option[Throwable] = {
    try {
      handler.handle(info, request, response)
      None
    } catch {
      case _: InterruptedException if phase.get == Phase.Switched => None
      case e: InterruptedException                                => throw e
      case e: Throwable                                           => Some(e)
    }
  }

  /**
   * Stops watching for disconnects and deadlines before a switch; lets a stopping server interrupt the handler after.
   */
  private def switching(watcher: DisconnectWatcher): ServedResponse.Switching = new ServedResponse.Switching {
    def prepare(): Unit = {
      watcher.stop()
      connection.readDeadline = None
      connection.writeDeadline = None
    }

    def switched(): Unit = {
      switchedHandler = Some(Thread.currentThread())
      phase.set(Phase.Switched)
      if (stopping()) {
        Thread.currentThread().interrupt()
      }
    }
  }

}

private object ServedConnection {

  /** Whether a connection waits for a request. */
  enum Phase {
    case Idle, Busy, Closed, Switched
  }
}
