package net.reactivecore.nativeio.http.message

import java.io.EOFException

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.http._

class HeadReaderSpec extends munit.FunSuite {
  private val limits = HttpLimits(maxStartLineBytes = 40, maxHeadBytes = 40)

  test("reads a request head") {
    MemoryConnection.cutEverywhere("POST /a?b=%20c HTTP/1.1\r\nHost: x\r\nA: b\r\n\r\n") { connection =>
      val expected = RequestHead(Method.POST, "/a?b=%20c", Seq(Header("Host", "x"), Header("A", "b")))
      assertEquals(readRequest(connection), Some(expected))
    }
  }

  test("reads a response head with and without a reason") {
    Seq(" Not Found", " ", "").foreach { reason =>
      MemoryConnection.cutEverywhere(s"HTTP/1.0 404$reason\r\nA: b\r\n\r\n") { connection =>
        val expected = ResponseHead(StatusCode.NotFound, Seq(Header("A", "b")), HttpVersion.Http10)
        assertEquals(readResponse(connection), expected)
      }
    }
  }

  test("skips one empty line before a request") {
    assertEquals(readRequest("\r\nGET / HTTP/1.0\r\n\r\n").map(_.target), Some("/"))
    assertEquals(refusedStatus("\r\n\r\nGET / HTTP/1.0\r\n\r\n"), StatusCode.BadRequest)
  }

  test("finds no request at the end of the stream") {
    assertEquals(readRequest(""), None)
    assertEquals(readRequest("\r\n"), None)
  }

  test("fails when the stream ends within a head") {
    val text = "GET / HTTP/1.1\r\nHost: x\r\n\r\n"
    (1 until text.length).foreach(length => intercept[EOFException](readRequest(text.take(length))))
  }

  Seq(
    "lower case version" -> "GET / http/1.1",
    "missing version"    -> "GET /",
    "two spaces"         -> "GET  / HTTP/1.1",
    "space at the end"   -> "GET / HTTP/1.1 ",
    "invalid method"     -> "G@T / HTTP/1.1",
    "relative target"    -> "GET a HTTP/1.1"
  ).foreach { case (name, line) =>
    test(s"refuses a request line: $name") {
      assertEquals(refusedStatus(s"$line\r\nHost: x\r\n\r\n"), StatusCode.BadRequest)
    }
  }

  test("HTTP/1.1 needs one Host header, HTTP/1.0 allows one") {
    Seq("1.1\r\n", "1.1\r\nHost: x\r\nhost: x\r\n", "1.0\r\nHost: x\r\nHost: y\r\n").foreach { text =>
      assertEquals(refusedStatus(s"GET / HTTP/$text\r\n"), StatusCode.BadRequest)
    }
    assert(readRequest("GET / HTTP/1.0\r\n\r\n").isDefined)
  }

  test("refuses other versions") {
    Seq("HTTP/2.0", "HTTP/0.9", "HTTP/1.2").foreach { version =>
      assertEquals(refusedStatus(s"GET / $version\r\n\r\n"), StatusCode.HttpVersionNotSupported)
    }
  }

  test("accepts heads up to the limits and refuses longer ones") {
    val path   = "/" * (limits.maxStartLineBytes - "GET  HTTP/1.0".length)
    val filler = "x" * (limits.maxHeadBytes - "A: \r\n".length)
    assert(readRequest(s"GET $path HTTP/1.0\r\nA: $filler\r\n\r\n").isDefined)
    assertEquals(refusedStatus(s"GET /$path HTTP/1.0\r\n\r\n"), StatusCode.UriTooLong)
    assertEquals(refusedStatus(s"GET / HTTP/1.0\r\nA: x$filler\r\n\r\n"), StatusCode.RequestHeaderFieldsTooLarge)
  }

  test("refuses malformed status lines") {
    Seq("HTTP/1.1 20 OK", "HTTP/1.1 2000", "HTTP/1.1 2x0 OK", "HTTP/1.1 099 A", "HTTP/1.1  200 OK", "200 OK").foreach {
      line => intercept[HttpException](readResponse(new MemoryConnection(s"$line\r\n\r\n")))
    }
  }

  private def readRequest(text: String): Option[RequestHead] = readRequest(new MemoryConnection(text))

  private def readRequest(connection: MemoryConnection): Option[RequestHead] = {
    val input = new MessageInput(connection)
    HeadReader.readRequestLine(input, limits).map(HeadReader.readRequestHeaders(_, input, limits))
  }

  private def readResponse(connection: MemoryConnection): ResponseHead = {
    HeadReader.readResponse(new MessageInput(connection), limits)
  }

  private def refusedStatus(text: String): StatusCode = intercept[HttpException](readRequest(text)).status
}
