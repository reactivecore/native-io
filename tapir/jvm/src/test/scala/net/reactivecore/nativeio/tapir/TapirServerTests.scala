package net.reactivecore.nativeio.tapir

import java.util.concurrent.CompletableFuture
import scala.concurrent.duration.FiniteDuration

import cats.effect.{IO, Resource}
import cats.effect.unsafe.implicits.global
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AsyncFunSuite
import ox.{never, supervised}
import sttp.monad.{IdentityMonad, MonadError}
import sttp.shared.Identity
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.tests._
import sttp.tapir.tests.Port

import net.reactivecore.nativeio.http.server.{HttpHandler, HttpServer, HttpServerOptions}

/**
 * tapir's shared server tests, run against [[NativeIoSyncServer]]. Not run: files, also in basic tests, multipart and
 * static content (not supported yet), WebSockets (#13).
 */
class TapirServerTests extends AsyncFunSuite with BeforeAndAfterAll {
  private given MonadError[Identity] = IdentityMonad

  private val (backend, stopBackend) = backendResource.allocated.unsafeRunSync()

  {
    val interpreter      = new TestInterpreter()
    val createServerTest = new DefaultCreateServerTest(backend, interpreter)
    val tests            =
      new AllServerTests(
        createServerTest,
        interpreter,
        backend,
        file = false,
        multipart = false,
        staticContent = false
      ).tests() ++ new ServerStreamingTests(createServerTest).tests(OxStreams)(_.runDrain())
    tests.filterNot(_.name.startsWith(FileEndpoint)).foreach(t => test(t.name)(t.f()))
  }

  /** The start of the names of basic tests with file bodies. */
  private def FileEndpoint: String = "Endpoint[echo file]"

  override protected def afterAll(): Unit = {
    stopBackend.unsafeRunSync()
    super.afterAll()
  }
}

/** Runs tapir's test endpoints on an [[HttpServer]] on a free port of `localhost`. */
private final class TestInterpreter
    extends TestServerInterpreter[Identity, OxStreams, NativeIoSyncServerOptions, HttpHandler] {

  def route(es: List[ServerEndpoint[OxStreams, Identity]], interceptors: Interceptors): HttpHandler = {
    NativeIoSyncServerInterpreter(es, interceptors(NativeIoSyncServerOptions.customiseInterceptors).options)
  }

  def server(route: HttpHandler, gracefulShutdownTimeout: Option[FiniteDuration]): Resource[IO, Port] = {
    Resource.make(IO.blocking(TestInterpreter.start(route)))(running => IO.blocking(running.stop())).map(_.port)
  }
}

private object TestInterpreter {

  /** A server running in a scope on a thread of its own. */
  final class Running(val port: Int, server: HttpServer, scope: Thread) {

    /** Stops the server gracefully and ends its scope. */
    def stop(): Unit = {
      server.stop()
      scope.interrupt()
      scope.join()
    }
  }

  /** Starts a server for `handler`. */
  def start(handler: HttpHandler): Running = {
    val started = new CompletableFuture[HttpServer]()
    val scope   = Thread.ofVirtual().start { () =>
      try {
        supervised {
          started.complete(HttpServer.start(HttpServerOptions(host = "localhost", port = 0), handler))
          never
        }
      } catch {
        case _: InterruptedException => ()
        case e: Throwable            => started.completeExceptionally(e): Unit
      }
    }
    val server  = started.get()
    new Running(server.localAddress.getPort, server, scope)
  }
}
