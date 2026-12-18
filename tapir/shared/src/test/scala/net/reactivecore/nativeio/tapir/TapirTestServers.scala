package net.reactivecore.nativeio.tapir

import scala.util.Using

import sttp.capabilities.WebSockets
import sttp.model.{Header, Method, StatusCode}
import sttp.shared.Identity
import sttp.tapir.server.ServerEndpoint

import net.reactivecore.nativeio.TcpConnection
import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.{HttpClientConnection, RequestHead}
import net.reactivecore.nativeio.http.server.{HttpServer, HttpServerEvents, RecordedEvents, TestServers}

/** Runs tapir endpoints on test servers and sends requests to them. */
object TapirTestServers {

  /**
   * Runs `body` with a server for `endpoints` on a free port, which reports to `events` and stops gracefully
   * afterwards.
   */
  def withEndpoints[A](
      endpoints: List[ServerEndpoint[OxStreams & WebSockets, Identity]],
      options: NativeIoSyncServerOptions = NativeIoSyncServerOptions.default,
      events: HttpServerEvents = new RecordedEvents()
  )(body: HttpServer => A): A = {
    TestServers.withServer(TestServers.options(events))(NativeIoSyncServerInterpreter(endpoints, options))(body)
  }

  /** Sends one request on a new connection, with `Host: localhost` unless `headers` has one; returns the response. */
  def send(
      server: HttpServer,
      method: Method,
      target: String,
      headers: Seq[Header] = Nil,
      body: String = ""
  ): Reply = {
    send(TestServers.connect(server), method, target, headers, body)
  }

  /** Sends one request on `connection`, as `send` does for a server, and closes it afterwards. */
  def send(connection: TcpConnection, method: Method, target: String, headers: Seq[Header], body: String): Reply = {
    Using.resource(new HttpClientConnection(connection)) { http =>
      val host     = if (headers.exists(_.is("Host"))) Nil else Seq(Header("Host", "localhost"))
      http.writeRequest(RequestHead(method, target, host ++ headers), body.getBytes("UTF-8"))
      val response = http.readResponse()
      Reply(response.head.status, response.head.headers, new String(readAll(response.body), "UTF-8"))
    }
  }

  /** A response with its body as text. */
  final case class Reply(status: StatusCode, headers: Seq[Header], body: String) {

    /** Returns the value of the first header named `name`. */
    def header(name: String): Option[String] = headers.find(_.is(name)).map(_.value)
  }
}
