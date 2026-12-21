package net.reactivecore.nativeio.tapir

import sttp.model.{HeaderNames, Method}
import sttp.tapir._
import sttp.ws.{WebSocketClosed, WebSocketFrame}

import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.Fork
import net.reactivecore.nativeio.http.server.{HttpServer, RecordedEvents, TestServers}
import net.reactivecore.nativeio.http.websocket.WebSocket

class TapirWebSocketSpec extends munit.FunSuite {

  private val echo = endpoint
    .out(header(HeaderNames.SecWebSocketProtocol, "echo"))
    .out(webSocketBody[String, CodecFormat.TextPlain, String, CodecFormat.TextPlain](OxStreams))
    .handleSuccess(_ => (requests => requests.map(request => s"echo: $request")))

  test("a pipe answers the messages of a WebSocket, with fragments joined, until the client closes") {
    TapirTestServers.withEndpoints(List(echo)) { server =>
      val socket = connect(server)
      assertEquals(socket.subprotocol, Some("echo"))
      socket.send(WebSocketFrame.Text("a", finalFragment = false, None))
      socket.send(WebSocketFrame.Text("b", finalFragment = true, None))
      assertEquals(socket.receive(), WebSocketFrame.text("echo: ab"))
      socket.close()
      intercept[WebSocketClosed](socket.receive())
    }
  }

  test("the server closes a WebSocket with 1001 when it stops") {
    TapirTestServers.withEndpoints(List(echo)) { server =>
      val socket  = connect(server)
      socket.send(WebSocketFrame.text("x"))
      assertEquals(socket.receive(), WebSocketFrame.text("echo: x"))
      val closing = new Fork(socket.receive())
      server.stop()
      assertEquals(closing.join(), Right(WebSocketFrame.Close(1001, "")))
    }
  }

  test("a peer that breaks the protocol is not reported as a failure") {
    val events = new RecordedEvents()
    TapirTestServers.withEndpoints(List(echo), events = events) { server =>
      val connection = TestServers.connect(server)
      val socket     = WebSocket.connect(connection, "localhost", "/", Seq("echo"))
      connection.write(Array(0x81, 0x01, 'x').map(_.toByte), 0, 3)
      assertEquals(Some(socket.receive()).collect { case close: WebSocketFrame.Close => close.statusCode }, Some(1002))
      eventually(assert(events.lines.nonEmpty))
    }
    assertEquals(events.lines, Seq("handled GET / 101"))
  }

  test("a request without a WebSocket handshake gets 400") {
    TapirTestServers.withEndpoints(List(echo)) { server =>
      assertEquals(TapirTestServers.send(server, Method.GET, "/").status.code, 400)
    }
  }

  private def connect(server: HttpServer): WebSocket = {
    WebSocket.connect(TestServers.connect(server), "localhost", "/", Seq("echo"))
  }
}
