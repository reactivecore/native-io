package net.reactivecore.nativeio.http.message

import sttp.model.{Header, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, MemoryConnection}

class HeaderLinesSpec extends munit.FunSuite {
  test("reads headers up to the empty line") {
    val lines = headerLines("X-Empty:\r\nx-A: \t b:c, é \t\r\n\r\nrest", limit = 100)
    assertEquals(lines.next(), Some(Header("X-Empty", "")))
    assertEquals(lines.next(), Some(Header("x-A", "b:c, é")))
    assertEquals(lines.next(), None)
  }

  test("refuses malformed lines") {
    Seq("a", " a: b", "a : b", ": b", "a b: c", "a: \u0000", "a: b\u007f").foreach { line =>
      val refused = intercept[HttpException](headerLines(s"$line\r\n\r\n", limit = 100).next())
      assertEquals(refused.status, StatusCode.BadRequest, line)
    }
  }

  test("limits all lines together, without the empty one") {
    val text  = "A: 1\r\nB: 2\r\n\r\n"
    val exact = headerLines(text, limit = 12)
    assertEquals(Seq.fill(3)(exact.next()).flatten.size, 2)
    val short = headerLines(text, limit = 11)
    short.next()
    assertEquals(intercept[HttpException](short.next()).status, StatusCode.RequestHeaderFieldsTooLarge)
  }

  private def headerLines(text: String, limit: Int): HeaderLines = {
    new HeaderLines(new MessageInput(new MemoryConnection(text)), limit)
  }
}
