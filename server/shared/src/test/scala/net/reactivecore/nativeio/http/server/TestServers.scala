package net.reactivecore.nativeio.http.server

import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.duration.Duration

import ox.supervised
import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.{Fork, TcpConnection}
import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.{HttpClientConnection, RequestHead, ResponseHead}

/** Runs servers on free ports and sends requests to them. */
object TestServers {

  /**
   * Options of a test server: a free port of the loopback address, events reported to `events`, client disconnects
   * watched from the start of a handler.
   */
  def options(events: HttpServerEvents = new RecordedEvents()): HttpServerOptions = {
    HttpServerOptions(host = "127.0.0.1", port = 0, events = events, disconnectWatchDelay = Duration.Zero)
  }

  /** Runs `body` with a server that stops gracefully afterwards, or at once when `body` fails. */
  def withServer[A](options: HttpServerOptions)(handler: HttpHandler)(body: HttpServer => A): A = {
    supervised {
      val server = HttpServer.start(options, handler)
      val result = body(server)
      server.stop()
      result
    }
  }

  /** Answers every request with `200` and its body. */
  val echo: HttpHandler = (_, request, response) => {
    response.write(ResponseHead(StatusCode.Ok), readAll(request.body))
  }

  /** Waits until `latch` is open; fails when it does not open within `Fork.TimeoutMillis`. */
  def awaitOpen(latch: CountDownLatch): Unit = {
    if (!latch.await(Fork.TimeoutMillis, TimeUnit.MILLISECONDS)) {
      throw new AssertionError(s"Not opened within ${Fork.TimeoutMillis} ms")
    }
  }

  /** Waits until `condition` holds; fails when it does not within `Fork.TimeoutMillis`. */
  def awaitCondition(condition: => Boolean): Unit = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Fork.TimeoutMillis)
    while (!condition) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError(s"Condition not met within ${Fork.TimeoutMillis} ms")
      }
      Thread.sleep(PollMillis)
    }
  }

  /** Milliseconds between two checks of a condition. */
  private val PollMillis = 5L

  /** Connects to `server` without HTTP. */
  def connect(server: HttpServer): TcpConnection = connect(server.localAddress.getPort)

  /** Connects to `port` of the loopback address. */
  def connect(port: Int): TcpConnection = TcpConnection.connect("127.0.0.1", port)

  /** Sends a request over `http` and returns status and body of the response. */
  def exchange(http: HttpClientConnection, target: String, body: String = ""): (StatusCode, String) = {
    http.writeRequest(RequestHead(Method.POST, target, Seq(Header("Host", "localhost"))), body.getBytes)
    val response = http.readResponse()
    (response.head.status, new String(readAll(response.body)))
  }

  /** Sends one request on a new connection and returns status and body of the response. */
  def exchange(server: HttpServer, target: String): (StatusCode, String) = {
    val http = new HttpClientConnection(connect(server))
    try {
      exchange(http, target)
    } finally {
      http.close()
    }
  }
}
