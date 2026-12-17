package net.reactivecore.nativeio.loadtest

import io.circe.Codec
import sttp.tapir._
import sttp.tapir.json.circe._

import net.reactivecore.nativeio.tapir.NativeIoSyncServer

/** The server of the load test: `GET /hello?name=…` answers with a JSON greeting. */
object LoadTestServer {

  /** Most connections served at once, above the connections of the load test. */
  val MaxConnections: Int = 20000

  /** Length of the queue of connections not yet accepted. */
  val Backlog: Int = 4096

  /**
   * Serves until the process ends.
   *
   * @param args
   *   the TCP port
   */
  def main(args: Array[String]): Unit = {
    val port = args.headOption.fold(8080)(_.toInt)
    NativeIoSyncServer()
      .port(port)
      .modifyServerOptions { options =>
        options.copy(maxConnections = MaxConnections, listen = options.listen.copy(backlog = Backlog))
      }
      .addEndpoint(hello)
      .startAndWait()
  }

  private val hello = endpoint.get
    .in("hello")
    .in(query[String]("name"))
    .out(jsonBody[Greeting])
    .handleSuccess(name => Greeting(s"Hello, $name!"))
}

/** The answer of the load test's endpoint. */
final case class Greeting(message: String) derives Codec.AsObject, Schema
