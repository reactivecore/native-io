package net.reactivecore.nativeio.http.websocket

import net.reactivecore.nativeio.http.MemoryConnection

class FrameSpec extends munit.FunSuite {
  import Wire.{frame, show}

  test("reads frames in pieces of any size, masked and not") {
    val frames = Seq(frame(Opcode.Text, "hello", fin = false), frame(Opcode.Ping, ""), frame(Opcode.Continuation, "x"))
    Seq(true, false).foreach { masked =>
      MemoryConnection.cutEverywhere(Wire.encode(masked, frames*)) { connection =>
        val reader = new FrameReader(connection, masked, Int.MaxValue)
        val read   = Iterator.continually(reader.read()).takeWhile(_.isDefined).flatten.toSeq
        assertEquals(read.map(show), frames.map(show))
      }
    }
  }

  test("writes payloads at the limits of the 7-, 16- and 64-bit lengths") {
    Seq(0, 125, 126, 65535, 65536).foreach { length =>
      val sent = frame(Opcode.Binary, "x" * length)
      Seq(true, false).foreach { masked =>
        assertEquals(Wire.decode(masked, Wire.encode(masked, sent)).map(show), Seq(show(sent)))
      }
    }
  }

  test("refuses frames that break the protocol, with the close code to send") {
    val cases = Seq(
      "Á\u0080" + "\u0000" * 4                      -> CloseCode.ProtocolError, // reserved bit
      "\u0083\u0080" + "\u0000" * 4                 -> CloseCode.ProtocolError, // unknown opcode
      "\u0081\u0000"                                -> CloseCode.ProtocolError, // unmasked
      "\u0009\u0080" + "\u0000" * 4                 -> CloseCode.ProtocolError, // fragmented ping
      "\u0089þ\u0000~" + "\u0000" * 4               -> CloseCode.ProtocolError, // long ping
      "\u0082ÿ\u0080" + "\u0000" * 7 + "\u0000" * 4 -> CloseCode.ProtocolError, // highest length bit
      "\u0082\u0085" + "\u0000" * 4 + "hello"       -> CloseCode.TooBig
    )
    cases.foreach { case (text, code) =>
      val reader = new FrameReader(new MemoryConnection(text), masked = true, maxFrame = 4)
      assertEquals(intercept[WebSocketProtocolException](reader.read()).code, code, text)
    }
  }

  test("refuses a masked frame from a server") {
    val reader = new FrameReader(new MemoryConnection(Wire.encode(masked = true, frame(Opcode.Text, "x"))), false, 10)
    assertEquals(intercept[WebSocketProtocolException](reader.read()).code, CloseCode.ProtocolError)
  }
}
