package net.reactivecore.nativeio.http.websocket

import java.nio.charset.StandardCharsets.UTF_8

import sttp.ws.{WebSocketClosed, WebSocketFrame}

import net.reactivecore.nativeio.http.MemoryConnection

class WebSocketSpec extends munit.FunSuite {
  import Wire.{frame, show}

  test("receives a message in fragments, with a character split between them and a ping in between") {
    val e                    = new String("é".getBytes(UTF_8), "ISO-8859-1")
    val (socket, connection) = server(
      frame(Opcode.Text, "h" + e.take(1), fin = false),
      frame(Opcode.Ping, "p"),
      frame(Opcode.Continuation, e.drop(1))
    )
    assertEquals(socket.receive(), WebSocketFrame.Text("h", finalFragment = false, None))
    assert(socket.receive().isInstanceOf[WebSocketFrame.Ping])
    assertEquals(socket.receive(), WebSocketFrame.Text("é", finalFragment = true, None))
    assertEquals(sent(connection), Seq(show(frame(Opcode.Pong, "p"))))
  }

  test("answers a close frame with its code and ends the connection") {
    val (socket, connection) = server(frame(Opcode.Close, "\u0003èbye"))
    assertEquals(socket.receive(), WebSocketFrame.Close(1000, "bye"))
    assertEquals(sent(connection), Seq(show(frame(Opcode.Close, "\u0003è"))))
    assert(connection.isClosed)
    intercept[WebSocketClosed](socket.receive())
    intercept[WebSocketClosed](socket.send(WebSocketFrame.text("late")))
  }

  test("closes with the code of the rule a peer breaks") {
    val cases = Seq(
      Seq(frame(Opcode.Continuation, "x"))                                            -> CloseCode.ProtocolError,
      Seq(frame(Opcode.Text, "x", fin = false), frame(Opcode.Binary, "y"))            -> CloseCode.ProtocolError,
      Seq(frame(Opcode.Text, "Ã("))                                                   -> CloseCode.InvalidPayload,
      Seq(frame(Opcode.Text, "í \u0080"))                                             -> CloseCode.InvalidPayload,
      Seq(frame(Opcode.Text, "Ã", fin = false), frame(Opcode.Continuation, ""))       -> CloseCode.InvalidPayload,
      Seq(frame(Opcode.Text, "í¿¿"))                                                  -> CloseCode.InvalidPayload,
      Seq(frame(Opcode.Close, "\u0003"))                                              -> CloseCode.ProtocolError,
      Seq(frame(Opcode.Close, "\u0003í"))                                             -> CloseCode.ProtocolError,
      Seq(frame(Opcode.Close, "\u0003èÿ"))                                            -> CloseCode.InvalidPayload,
      Seq(frame(Opcode.Binary, "abc", fin = false), frame(Opcode.Continuation, "de")) -> CloseCode.TooBig
    )
    cases.foreach { case (frames, code) =>
      val (socket, connection) = server(frames*)
      val failure              = intercept[WebSocketProtocolException](Iterator.continually(socket.receive()).toSeq)
      assertEquals(failure.code, code, frames.map(show))
      assertEquals(sent(connection).last.take(2), (true, Opcode.Close), frames.map(show))
      assert(connection.isClosed)
    }
  }

  test("refuses to send once the connection ended without a close frame") {
    val (socket, connection) = server()
    intercept[WebSocketClosed](socket.receive())
    intercept[WebSocketClosed](socket.send(WebSocketFrame.text("late")))
    assertEquals(connection.written, "")
  }

  test("sends a fragmented message with continuation frames, and a ping in between") {
    val (socket, connection) = server()
    socket.send(WebSocketFrame.Text("a", finalFragment = false, None))
    socket.send(WebSocketFrame.ping)
    socket.send(WebSocketFrame.Text("b", finalFragment = true, None))
    socket.send(WebSocketFrame.binary(Array[Byte](1)))
    assertEquals(
      sent(connection),
      Seq(
        show(frame(Opcode.Text, "a", fin = false)),
        show(frame(Opcode.Ping, "")),
        show(frame(Opcode.Continuation, "b")),
        show(frame(Opcode.Binary, "\u0001"))
      )
    )
  }

  test("closes and waits for the close frame of the peer, discarding data") {
    val (socket, connection) = server(frame(Opcode.Text, "late"), frame(Opcode.Close, ""))
    socket.close(1001, "away")
    assertEquals(sent(connection), Seq(show(frame(Opcode.Close, "\u0003éaway"))))
    assert(connection.isClosed)
  }

  /** A server's WebSocket that receives `frames` from a client. */
  private def server(frames: Frame*): (WebSocket, MemoryConnection) = {
    val connection = new MemoryConnection(Wire.encode(masked = true, frames*))
    (WebSocket.server(connection, options = WebSocketOptions(maxMessageBytes = 4)), connection)
  }

  /** The frames the server sent. */
  private def sent(connection: MemoryConnection): Seq[(Boolean, Int, String)] = {
    Wire.decode(masked = false, connection.written).map(show)
  }
}
