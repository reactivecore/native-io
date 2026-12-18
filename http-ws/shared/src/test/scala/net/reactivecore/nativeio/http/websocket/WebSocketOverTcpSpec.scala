package net.reactivecore.nativeio.http.websocket

import sttp.ws.{WebSocketClosed, WebSocketFrame}

import net.reactivecore.nativeio.Fork
import net.reactivecore.nativeio.http.server.{HttpHandler, HttpServer, TestServers}

class WebSocketOverTcpSpec extends munit.FunSuite {

  test("a client exchanges messages with the server, and closes") {
    TestServers.withServer(TestServers.options())(echo) { server =>
      val socket = connect(server)
      assertEquals(socket.subprotocol, Some("echo"))
      socket.send(WebSocketFrame.text("hello"))
      socket.send(WebSocketFrame.Binary(Array[Byte](1), finalFragment = false, None))
      socket.send(WebSocketFrame.Binary(Array[Byte](2), finalFragment = true, None))
      assertEquals(socket.receive(), WebSocketFrame.text("hello"))
      assertEquals(binary(socket.receive()), (Seq[Byte](1), false))
      assertEquals(binary(socket.receive()), (Seq[Byte](2), true))
      socket.close()
      intercept[WebSocketClosed](socket.receive())
    }
  }

  test("the server closes with 1001 when it stops, also after the disconnect watching started") {
    TestServers.withServer(TestServers.options())(echo) { server =>
      val socket  = connect(server)
      val closing = new Fork(socket.receive())
      server.stop()
      assertEquals(closing.join(), Right(WebSocketFrame.Close(1001, "")))
    }
  }

  test("the server refuses a request that does not open a WebSocket") {
    TestServers.withServer(TestServers.options())(echo) { server =>
      assertEquals(TestServers.exchange(server, "/")._1.code, 400)
    }
  }

  /** Echoes the data frames of a WebSocket with the subprotocol `echo`, until the client closes. */
  private val echo: HttpHandler = (_, request, response) => {
    WebSocketHandshake.accept(request.head, _.find(_ == "echo")) match {
      case HandshakeAnswer.Refused(refusal)   => response.write(refusal)
      case HandshakeAnswer.Accepted(accepted) =>
        val socket = WebSocket.server(response.switchProtocols(accepted), Some("echo"))
        Iterator.continually(socket.receive()).takeWhile(!_.isInstanceOf[WebSocketFrame.Close]).foreach {
          case data: WebSocketFrame.Data[?] => socket.send(data)
          case _                            => ()
        }
    }
  }

  private def connect(server: HttpServer): WebSocket = {
    WebSocket.connect(TestServers.connect(server), "localhost", "/", Seq("other", "echo"))
  }

  private def binary(frame: WebSocketFrame): (Seq[Byte], Boolean) = frame match {
    case WebSocketFrame.Binary(payload, fin, _) => (payload.toSeq, fin)
    case other                                  => fail(s"Not binary: $other")
  }
}
