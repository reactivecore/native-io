package net.reactivecore.nativeio.http.message

import java.io.EOFException

import sttp.model.StatusCode

import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.{HttpException, MemoryConnection}

class MessageInputSpec extends munit.FunSuite {
  test("reads lines, then the bytes after them") {
    MemoryConnection.cutEverywhere("first é\r\n\r\nrest") { connection =>
      val input = new MessageInput(connection)
      assertEquals(readLine(input), "first é")
      assertEquals(readLine(input), "")
      assertEquals(new String(readAll(input)), "rest")
    }
  }

  test("refuses CR and LF that are no line end") {
    Seq("a\nb\r\n", "a\rb\r\n", "a\r\r\n").foreach { text =>
      val input = new MessageInput(new MemoryConnection(text))
      assertEquals(intercept[HttpException](readLine(input)).status, StatusCode.BadRequest)
    }
  }

  test("refuses a line beyond the limit with the given status") {
    assertEquals(new MessageInput(new MemoryConnection("12345\r\n")).readLine(5, StatusCode.UriTooLong), "12345")
    val input = new MessageInput(new MemoryConnection("123456\r\n"))
    assertEquals(intercept[HttpException](input.readLine(5, StatusCode.UriTooLong)).status, StatusCode.UriTooLong)
  }

  test("fails when the stream ends within a line") {
    Seq("", "a", "a\r").foreach { text =>
      intercept[EOFException](readLine(new MessageInput(new MemoryConnection(text))))
    }
  }

  test("goes on with the same line after interrupts") {
    val connection = new MemoryConnection("ab\r\ncd\r\n".map(_.toString)*)
    val input      = new MessageInput(new InterruptingReader(connection))
    assertEquals(InterruptingReader.retry(readLine(input)), "ab")
    assertEquals(InterruptingReader.retry(readLine(input)), "cd")
  }

  test("atEnd consumes nothing and makes received bytes visible") {
    val input = new MessageInput(new MemoryConnection("a"))
    assert(!input.hasBuffered)
    assert(!input.atEnd())
    assert(input.hasBuffered)
    assertEquals(new String(readAll(input)), "a")
    assert(input.atEnd())
  }

  private def readLine(input: MessageInput): String = input.readLine(100, StatusCode.BadRequest)
}
