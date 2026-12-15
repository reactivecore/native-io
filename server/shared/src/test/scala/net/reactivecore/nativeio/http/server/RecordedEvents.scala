package net.reactivecore.nativeio.http.server

import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._

import sttp.model.StatusCode

import net.reactivecore.nativeio.http.RequestHead

/** Records the events of a server: failures as they are, the others as short lines. */
final class RecordedEvents extends HttpServerEvents {
  private val failureQueue = new ConcurrentLinkedQueue[Throwable]()
  private val lineQueue    = new ConcurrentLinkedQueue[String]()
  private val clientQueue  = new ConcurrentLinkedQueue[InetSocketAddress]()

  /** Returns the reported failures, in order. */
  def failures: Seq[Throwable] = failureQueue.asScala.toSeq

  /** Returns the other events, in order, such as `handled GET / 200`. */
  def lines: Seq[String] = lineQueue.asScala.toSeq

  /** Returns the client addresses of all events. */
  def clients: Seq[InetSocketAddress] = clientQueue.asScala.toSeq

  override def acceptFailed(failure: Throwable): Unit = failureQueue.add(failure): Unit

  override def connectionRejected(client: InetSocketAddress): Unit = record(client, "rejected")

  override def failed(client: InetSocketAddress, request: Option[RequestHead], failure: Throwable): Unit = {
    failureQueue.add(failure)
    record(client, s"failed${describe(request)}")
  }

  override def requestRefused(client: InetSocketAddress, status: StatusCode): Unit = {
    record(client, s"refused ${status.code}")
  }

  override def requestHandled(
      client: InetSocketAddress,
      request: RequestHead,
      status: StatusCode,
      duration: FiniteDuration
  ): Unit = {
    record(client, s"handled${describe(Some(request))} ${status.code}")
  }

  override def timedOut(client: InetSocketAddress, request: Option[RequestHead], phase: TimeoutPhase): Unit = {
    record(client, s"timed out $phase${describe(request)}")
  }

  private def record(client: InetSocketAddress, line: String): Unit = {
    clientQueue.add(client)
    lineQueue.add(line)
  }

  private def describe(request: Option[RequestHead]): String = {
    request.fold("")(head => s" ${head.method.method} ${head.target}")
  }
}
