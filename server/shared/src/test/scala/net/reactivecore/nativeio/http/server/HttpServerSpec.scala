package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{CompletableFuture, ConcurrentLinkedQueue, CountDownLatch}
import scala.util.{Try, Using}

import ox.{forkCancellable, never, supervised}
import sttp.model.StatusCode

import net.reactivecore.nativeio.{Fork, TcpListener}
import net.reactivecore.nativeio.TestConnections.{readAll, writeAll}
import net.reactivecore.nativeio.http.{HttpClientConnection, ResponseHead}
import net.reactivecore.nativeio.http.server.TestServers._

class HttpServerSpec extends munit.FunSuite {

  test("serves several requests per connection on a port of the system") {
    withServer(options())(echo) { server =>
      assert(server.localAddress.getPort > 0)
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        assertEquals(exchange(http, "/", "hello"), (StatusCode.Ok, "hello"))
        assertEquals(exchange(http, "/", "world"), (StatusCode.Ok, "world"))
      }
    }
  }

  test("a blocked handler does not hold up other connections") {
    val started              = new CountDownLatch(1)
    val release              = new CountDownLatch(1)
    val handler: HttpHandler = (request, response) => {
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
    withServer(options().copy(maxConnections = 1))(echo) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { first =>
        assertEquals(exchange(first, "/", "a"), (StatusCode.Ok, "a"))
        Using.resource(connect(server)) { second =>
          assert(Try(readAll(second)).fold(_.isInstanceOf[IOException], _.isEmpty))
        }
        assertEquals(exchange(first, "/", "b"), (StatusCode.Ok, "b"))
      }
    }
  }

  test("answers a failing handler with 500, reports it and goes on") {
    val errors               = new ConcurrentLinkedQueue[Throwable]()
    val handler: HttpHandler = (request, response) => {
      request.head.target match {
        case "/fail"   => throw new IllegalArgumentException("failed")
        case "/silent" => ()
        case _         => response.write(ResponseHead(StatusCode.Ok))
      }
    }
    withServer(options(errors))(handler) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        assertEquals(exchange(http, "/fail")._1, StatusCode.InternalServerError)
        assertEquals(exchange(http, "/silent")._1, StatusCode.InternalServerError)
        assertEquals(exchange(http, "/")._1, StatusCode.Ok)
      }
    }
    assertEquals(errors.size, 2)
  }

  test("closes the connection when a handler fails after starting the response") {
    val handler: HttpHandler = (_, response) => {
      writeAll(response.start(ResponseHead(StatusCode.Ok)), "partial".getBytes)
      throw new IllegalStateException("failed")
    }
    withServer(options())(handler) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        intercept[IOException](exchange(http, "/"))
      }
    }
  }

  test("ending the scope stops at once: the port is free and handlers are interrupted") {
    val port                 = new CompletableFuture[Int]()
    val started              = new CountDownLatch(1)
    val finalized            = new AtomicBoolean(false)
    val handler: HttpHandler = (_, _) => {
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
