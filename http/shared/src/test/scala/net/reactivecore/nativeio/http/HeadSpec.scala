package net.reactivecore.nativeio.http

import java.io.EOFException

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.http.message.{HeadReader, HeadWriter, MessageInput, MessageOutput}

class HeadSpec extends munit.FunSuite {
  private val limits = HttpLimits(maxStartLine = 40, maxHeaders = 40)

  test("reads a request head") {
    val text = "POST /a?b=%20c HTTP/1.1\r\nHost: x\r\nX-Empty:\r\nx-A: \t b, é \t\r\n\r\n"
    MemoryConnection.cutEverywhere(text) { connection =>
      val headers = Seq(Header("Host", "x"), Header("X-Empty", ""), Header("x-A", "b, é"))
      assertEquals(readRequest(connection), Some(RequestHead(Method.POST, "/a?b=%20c", headers)))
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
    "lower case version"             -> "GET / http/1.1\r\n\r\n",
    "missing version"                -> "GET /\r\n\r\n",
    "two spaces"                     -> "GET  / HTTP/1.1\r\n\r\n",
    "space at the end"               -> "GET / HTTP/1.1 \r\n\r\n",
    "invalid method"                 -> "G@T / HTTP/1.1\r\n\r\n",
    "relative target"                -> "GET a HTTP/1.1\r\n\r\n",
    "relative target with a URI"     -> "GET a?b=http://x HTTP/1.1\r\n\r\n",
    "character beyond ASCII"         -> "GET /é HTTP/1.1\r\n\r\n",
    "LF without CR"                  -> "GET / HTTP/1.1\nHost: x\r\n\r\n",
    "CR without LF"                  -> "GET / HTTP/1.1\r\nHost: x\rA: b\r\n\r\n",
    "folded header"                  -> "GET / HTTP/1.1\r\nHost: x\r\n y\r\n\r\n",
    "space before the colon"         -> "GET / HTTP/1.1\r\nHost : x\r\n\r\n",
    "space before the first header"  -> "GET / HTTP/1.1\r\n Host: x\r\n\r\n",
    "header without a name"          -> "GET / HTTP/1.1\r\nHost: x\r\n: y\r\n\r\n",
    "header without a colon"         -> "GET / HTTP/1.1\r\nHost: x\r\ny\r\n\r\n",
    "control character in a value"   -> "GET / HTTP/1.1\r\nHost: x\u0000\r\n\r\n",
    "HTTP/1.1 without Host"          -> "GET / HTTP/1.1\r\n\r\n",
    "two Host headers"               -> "GET / HTTP/1.1\r\nHost: x\r\nhost: x\r\n\r\n",
    "two Host headers, even for 1.0" -> "GET / HTTP/1.0\r\nHost: x\r\nHost: y\r\n\r\n"
  ).foreach { case (name, text) =>
    test(s"refuses a request: $name") {
      assertEquals(refusedStatus(text), StatusCode.BadRequest)
    }
  }

  test("refuses other versions") {
    Seq("HTTP/2.0", "HTTP/0.9", "HTTP/1.2").foreach { version =>
      assertEquals(refusedStatus(s"GET / $version\r\n\r\n"), StatusCode.HttpVersionNotSupported)
    }
  }

  test("accepts lines up to the limits and refuses longer ones") {
    val path     = "/" * (limits.maxStartLine - "GET  HTTP/1.0".length)
    val filler   = "x" * (limits.maxHeaders - "A: \r\n".length)
    assert(readRequest(s"GET $path HTTP/1.0\r\nA: $filler\r\n\r\n").isDefined)
    assertEquals(refusedStatus(s"GET /$path HTTP/1.0\r\n\r\n"), StatusCode.UriTooLong)
    val tooLarge = StatusCode.RequestHeaderFieldsTooLarge
    assertEquals(refusedStatus(s"GET / HTTP/1.0\r\nA: x$filler\r\n\r\n"), tooLarge)
    assertEquals(refusedStatus(s"GET / HTTP/1.0\r\nA: $filler\r\nB: \r\n\r\n"), tooLarge)
  }

  test("refuses malformed status lines") {
    Seq("HTTP/1.1 20 OK", "HTTP/1.1 2000", "HTTP/1.1 2x0 OK", "HTTP/1.1 099 A", "HTTP/1.1  200 OK", "200 OK").foreach {
      line => intercept[HttpException](readResponse(new MemoryConnection(s"$line\r\n\r\n")))
    }
  }

  test("writes heads") {
    val connection = new MemoryConnection()
    val output     = new MessageOutput(connection)
    HeadWriter.writeRequest(output, RequestHead(Method.GET, "/a", Seq(Header("Host", "x"), Header("A", "é"))))
    HeadWriter.writeResponse(output, ResponseHead(StatusCode.Ok))
    output.flush()
    assertEquals(connection.written, "GET /a HTTP/1.1\r\nHost: x\r\nA: é\r\n\r\nHTTP/1.1 200 \r\n\r\n")
  }

  test("refuses to write invalid heads, writing nothing") {
    val connection = new MemoryConnection()
    val output     = new MessageOutput(connection)
    Seq(
      RequestHead(Method("GET /"), "/"),
      RequestHead(Method.GET, "/a b"),
      RequestHead(Method.GET, ""),
      RequestHead(Method.GET, "/", Seq(Header("A", "b\r\nC: d"))),
      RequestHead(Method.GET, "/", Seq(Header("A", "b\nC: d"))),
      RequestHead(Method.GET, "/", Seq(Header("A", "€"))),
      RequestHead(Method.GET, "/", Seq(Header("A: b\r\nC", "d")))
    ).foreach(head => intercept[IllegalArgumentException](HeadWriter.writeRequest(output, head)))
    output.flush()
    assertEquals(connection.written, "")
  }

  private def readRequest(connection: MemoryConnection): Option[RequestHead] = readRequest(connection, HttpLimits())

  private def readRequest(text: String): Option[RequestHead] = readRequest(new MemoryConnection(text), limits)

  private def readRequest(connection: MemoryConnection, limits: HttpLimits): Option[RequestHead] = {
    val input = new MessageInput(connection)
    HeadReader.readRequestLine(input, limits).map(HeadReader.readRequestHeaders(_, input, limits))
  }

  private def readResponse(connection: MemoryConnection): ResponseHead = {
    HeadReader.readResponse(new MessageInput(connection), limits)
  }

  private def refusedStatus(text: String): StatusCode = intercept[HttpException](readRequest(text)).status
}
