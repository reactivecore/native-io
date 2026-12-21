package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{CompletableFuture, CountDownLatch}
import scala.util.{Try, Using}

import ox.{forkCancellable, never, supervised}
import sttp.model.StatusCode

import net.reactivecore.nativeio.{Fork, TcpListener}
import net.reactivecore.nativeio.TestConnections.{readAll, writeAll}
import net.reactivecore.nativeio.http.{HttpClientConnection, ResponseHead}
import net.reactivecore.nativeio.http.server.TestServers._

class HttpServerSpec extends munit.FunSuite {

  test("serves several requests per connection on a port of the system and reports them") {
    val events = new RecordedEvents()
    withServer(options(events))(echo) { server =>
      assert(server.localAddress.getPort > 0)
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        assertEquals(exchange(http, "/", "hello"), (StatusCode.Ok, "hello"))
        assertEquals(exchange(http, "/", "world"), (StatusCode.Ok, "world"))
      }
    }
    assertEquals(events.lines, Seq("handled POST / 200", "handled POST / 200"))
    assert(events.clients.forall(_.getAddress.isLoopbackAddress), events.clients)
  }

  test("tells the handler both ends of the connection") {
    val handler: HttpHandler = (connection, _, response) => {
      response.write(ResponseHead(StatusCode.Ok), s"${connection.local} ${connection.remote}".getBytes)
    }
    withServer(options())(handler) { server =>
      Using.resource(connect(server)) { client =>
        val http = new HttpClientConnection(client)
        assertEquals(exchange(http, "/")._2, s"${client.remoteAddress} ${client.localAddress}")
      }
    }
  }

  test("refuses a malformed request and reports it") {
    val events = new RecordedEvents()
    withServer(options(events))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\n\r\n".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 400 "))
      }
    }
    assertEquals(events.lines, Seq("refused 400"))
  }

  test("a blocked handler does not hold up other connections") {
    val started              = new CountDownLatch(1)
    val release              = new CountDownLatch(1)
    val handler: HttpHandler = (_, request, response) => {
      if (request.head.target == "/block") {
        started.countDown()
        release.await()
      }
      response.write(ResponseHead(StatusCode.Ok))
    }
    withServer(options())(handler) { server =>
      val blocked = new Fork(exchange(server, "/block"))
      awaitOpen(started)
      assertEquals(exchange(server, "/"), (StatusCode.Ok, ""))
      release.countDown()
      assertEquals(blocked.join().map(_._1), Right(StatusCode.Ok))
    }
  }

  test("closes connections above the limit right after accepting them") {
    val events = new RecordedEvents()
    withServer(options(events).copy(maxConnections = 1))(echo) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { first =>
        assertEquals(exchange(first, "/", "a"), (StatusCode.Ok, "a"))
        Using.resource(connect(server)) { second =>
          assert(Try(readAll(second)).fold(_.isInstanceOf[IOException], _.isEmpty))
        }
        assertEquals(exchange(first, "/", "b"), (StatusCode.Ok, "b"))
      }
    }
    assert(events.lines.contains("rejected"), events.lines)
  }

  test("answers a failing handler with 500, reports it and goes on") {
    val events               = new RecordedEvents()
    val handler: HttpHandler = (_, request, response) => {
      request.head.target match {
        case "/fail"   => throw new IllegalArgumentException("failed")
        case "/silent" => ()
        case _         => response.write(ResponseHead(StatusCode.Ok))
      }
    }
    withServer(options(events))(handler) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        assertEquals(exchange(http, "/fail")._1, StatusCode.InternalServerError)
        assertEquals(exchange(http, "/silent")._1, StatusCode.InternalServerError)
        assertEquals(exchange(http, "/")._1, StatusCode.Ok)
      }
    }
    val expected             = Seq(
      "failed POST /fail",
      "handled POST /fail 500",
      "failed POST /silent",
      "handled POST /silent 500",
      "handled POST / 200"
    )
    assertEquals(events.lines, expected)
    assertEquals(events.failures.size, 2)
  }

  test("closes the connection when a handler fails after starting the response") {
    val handler: HttpHandler = (_, _, response) => {
      writeAll(response.start(ResponseHead(StatusCode.Ok)), "partial".getBytes)
      throw new IllegalStateException("failed")
    }
    withServer(options())(handler) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        intercept[IOException](exchange(http, "/"))
      }
    }
  }

  test("answers fatal errors and timeouts of a handler's own with 500, without ending the server") {
    val events               = new RecordedEvents()
    val handler: HttpHandler = (_, request, response) => {
      request.head.target match {
        case "/fatal"   => throw new StackOverflowError()
        case "/timeout" => throw new SocketTimeoutException("backend")
        case _          => response.write(ResponseHead(StatusCode.Ok))
      }
    }
    withServer(options(events))(handler) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        assertEquals(exchange(http, "/fatal")._1, StatusCode.InternalServerError)
        assertEquals(exchange(http, "/timeout")._1, StatusCode.InternalServerError)
        assertEquals(exchange(http, "/")._1, StatusCode.Ok)
      }
    }
    val expected             = Seq(
      "failed POST /fatal",
      "handled POST /fatal 500",
      "failed POST /timeout",
      "handled POST /timeout 500",
      "handled POST / 200"
    )
    assertEquals(events.lines, expected)
  }

  test("answers a refused request body with its status") {
    val events = new RecordedEvents()
    withServer(options(events))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "POST / HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 400 "))
      }
    }
    assertEquals(events.lines, Seq("refused 400", "handled POST / 400"))
  }

  test("reports a response the handler did not finish") {
    val events               = new RecordedEvents()
    val handler: HttpHandler = (_, _, response) => {
      writeAll(response.start(ResponseHead(StatusCode.Ok)), "partial".getBytes)
    }
    withServer(options(events))(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes)
        readAll(client)
      }
    }
    assertEquals(events.lines, Seq("failed GET /"))
  }

  test("ending the scope stops at once: the port is free and handlers are interrupted") {
    val port                 = new CompletableFuture[Int]()
    val started              = new CountDownLatch(1)
    val finalized            = new AtomicBoolean(false)
    val handler: HttpHandler = (_, _, _) => {
      try {
        started.countDown()
        never
      } finally {
        finalized.set(true)
      }
    }
    supervised {
      val running = forkCancellable {
        supervised {
          port.complete(HttpServer.start(options(), handler).localAddress.getPort)
          never
        }
      }
      val client  = new Fork(Try(exchange(new HttpClientConnection(connect(port.get())), "/")))
      awaitOpen(started)
      running.cancel()
      assert(finalized.get)
      TcpListener.bind("127.0.0.1", port.get()).close()
      assert(client.join().exists(_.isFailure))
    }
  }
}
