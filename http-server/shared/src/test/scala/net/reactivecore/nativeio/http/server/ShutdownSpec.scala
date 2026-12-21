package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.util.{Try, Using}

import ox.{never, supervised}
import sttp.model.StatusCode

import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.Fork
import net.reactivecore.nativeio.TestConnections.{ShortMillis, readAll}
import net.reactivecore.nativeio.http.{HttpClientConnection, ResponseHead}
import net.reactivecore.nativeio.http.server.TestServers._

class ShutdownSpec extends munit.FunSuite {

  test("stop lets running requests finish, closes idle connections and refuses new ones") {
    val started              = new CountDownLatch(1)
    val release              = new CountDownLatch(1)
    val handler: HttpHandler = (_, request, response) => {
      if (request.head.target == "/slow") {
        started.countDown()
        release.await()
      }
      response.write(ResponseHead(StatusCode.Ok), "done".getBytes)
    }
    withServer(options())(handler) { server =>
      Using.Manager { use =>
        val idle    = use(connect(server))
        assertEquals(exchange(new HttpClientConnection(idle), "/")._1, StatusCode.Ok)
        val busy    = use(new HttpClientConnection(connect(server)))
        val running = new Fork(exchange(busy, "/slow"))
        awaitOpen(started)
        val stopped = new Fork(server.stop())
        assertEquals(readAll(idle).length, 0)
        eventually(assert(Try(connect(server).close()).isFailure))
        release.countDown()
        assertEquals(running.join(), Right((StatusCode.Ok, "done")))
        assert(!busy.isReusable)
        stopped.join().toTry.get
      }.get
    }
  }

  test("stop interrupts requests that do not finish in time") {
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
    withServer(options().copy(shutdownTimeout = ShortMillis.millis))(handler) { server =>
      val client = new Fork(Try(exchange(server, "/")))
      awaitOpen(started)
      server.stop()
      assert(finalized.get)
      assert(client.join().exists(_.isFailure))
    }
  }

  test("closing the server stops it") {
    supervised {
      val port = Using.resource(HttpServer.start(options(), echo)) { server =>
        assertEquals(exchange(server, "/"), (StatusCode.Ok, ""))
        server.localAddress.getPort
      }
      intercept[IOException](connect(port))
    }
  }

  test("stop returns at once after the scope ended") {
    val server = withServer(options())(echo)(identity)
    server.stop()
    intercept[IOException](connect(server))
  }
}
