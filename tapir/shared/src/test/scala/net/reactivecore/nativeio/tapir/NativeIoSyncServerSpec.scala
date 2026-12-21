package net.reactivecore.nativeio.tapir

import java.net.BindException
import java.util.concurrent.CountDownLatch
import scala.util.{Try, Using}

import ox.{forkCancellable, supervised}
import sttp.model.{Method, StatusCode}
import sttp.tapir._

import net.reactivecore.nativeio.{Fork, TcpListener}
import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.http.server.TestServers.{awaitOpen, connect}
import net.reactivecore.nativeio.tapir.TapirTestServers._

class NativeIoSyncServerSpec extends munit.FunSuite {
  private val echo = endpoint.post.in("echo").in(stringBody).out(stringBody).handleSuccess(identity)

  test("serves its endpoints in the current scope, on a port of the system") {
    supervised {
      val server = NativeIoSyncServer().host("127.0.0.1").port(0).addEndpoint(echo).start()
      assertEquals(send(server, Method.POST, "/echo", body = "hello").body, "hello")
    }
  }

  test("startAndWait throws when the server cannot start") {
    Using.resource(TcpListener.bind("127.0.0.1", 0)) { listener =>
      val server = NativeIoSyncServer().host("127.0.0.1").port(listener.localAddress.getPort)
      intercept[BindException](server.startAndWait())
    }
  }

  test("startAndWait serves until interrupted, then lets running requests finish") {
    val started = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val slow    = endpoint.get.in("slow").out(stringBody).handleSuccess { _ =>
      started.countDown()
      release.await()
      "done"
    }
    val port    = Using.resource(TcpListener.bind("127.0.0.1", 0))(_.localAddress.getPort)
    supervised {
      val running = forkCancellable {
        NativeIoSyncServer().host("127.0.0.1").port(port).addEndpoints(List(echo, slow)).startAndWait()
      }
      eventually(assert(Try(connect(port).close()).isSuccess))
      val client  = new Fork(send(connect(port), Method.GET, target = "/slow", headers = Nil, body = ""))
      awaitOpen(started)
      running.cancelNow()
      eventually(assert(Try(connect(port).close()).isFailure))
      release.countDown()
      val reply   = client.join().toTry.get
      assertEquals((reply.status, reply.body), (StatusCode.Ok, "done"))
      assertEquals(reply.header("Connection"), Some("close"))
    }
  }
}
