package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.net.InetSocketAddress
import java.nio.channels.ClosedChannelException
import java.util.concurrent.{ConcurrentHashMap, CountDownLatch, Semaphore, TimeUnit}
import scala.concurrent.duration._
import scala.util.control.NonFatal

import ox.{Ox, fork, releaseAfterScope, sleep, supervised}

import net.reactivecore.nativeio.{TcpConnection, TcpListener}

/**
 * An HTTP/1.1 server that answers each connection on its own virtual thread.
 *
 * Runs in the scope it was started in; when that scope ends, the server stops at once: it closes the listener and all
 * connections, and interrupts running handlers.
 */
final class HttpServer private (listener: TcpListener, options: HttpServerOptions, handler: HttpHandler) {
  @volatile private var stopping = false

  private val connections = ConcurrentHashMap.newKeySet[ServedConnection]()
  private val slots       = new Semaphore(options.maxConnections)
  private val stopped     = new CountDownLatch(1)

  /** Returns the address the server listens on, with the actual port when started with port `0`. */
  val localAddress: InetSocketAddress = listener.localAddress

  /**
   * Stops gracefully: accepts no further connections, closes idle ones, and lets running requests finish within the
   * `shutdownTimeout` of [[HttpServerOptions]] before interrupting them. Returns once all connections are closed.
   *
   * @throws InterruptedException
   *   when the thread is interrupted while waiting; the server goes on stopping
   */
  def stop(): Unit = {
    stopping = true
    listener.close()
    stopped.await()
  }

  private def run(): Unit = {
    try {
      supervised {
        acceptAll()
        connections.forEach(_.closeIfIdle())
        slots.tryAcquire(options.maxConnections, options.shutdownTimeout.toNanos, TimeUnit.NANOSECONDS)
      }
    } finally {
      finish()
    }
  }

  private def acceptAll()(using Ox): Unit = {
    while (!stopping) {
      try {
        serve(listener.accept())
      } catch {
        case _: ClosedChannelException if stopping => ()
        case e: IOException                        =>
          options.onError(e)
          sleep(HttpServer.AcceptRetryDelay)
      }
    }
  }

  private def serve(connection: TcpConnection)(using Ox): Unit = {
    if (!slots.tryAcquire()) {
      connection.close()
    } else {
      val served = new ServedConnection(connection, options, handler, () => stopping)
      connections.add(served)
      fork {
        try {
          served.run()
        } catch {
          case NonFatal(e) => options.onError(e)
        } finally {
          connections.remove(served)
          slots.release()
        }
      }
      ()
    }
  }

  private def finish(): Unit = {
    stopping = true
    try {
      listener.close()
    } finally {
      stopped.countDown()
    }
  }
}

object HttpServer {

  /**
   * Starts a server in the current scope.
   *
   * @param options
   *   address, limits and timeouts
   * @param handler
   *   answers the requests
   * @return
   *   the running server; it stops at once when the scope ends
   * @throws java.net.BindException
   *   when the address is in use
   * @throws java.net.UnknownHostException
   *   when the host of `options` does not resolve
   */
  def start(options: HttpServerOptions, handler: HttpHandler)(using Ox): HttpServer = {
    val server = new HttpServer(TcpListener.bind(options.host, options.port, options.listen), options, handler)
    releaseAfterScope(server.finish())
    fork(server.run())
    server
  }

  /** Time to wait after accepting failed, such as when the process has no file descriptors left. */
  private val AcceptRetryDelay = 100.millis
}
