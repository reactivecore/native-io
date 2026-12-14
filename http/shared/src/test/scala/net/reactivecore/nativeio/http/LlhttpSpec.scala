package net.reactivecore.nativeio.http

import java.nio.charset.StandardCharsets.ISO_8859_1

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.TestConnections.readAll

/**
 * Messages from the [[https://github.com/nodejs/llhttp/tree/main/test test suite of llhttp]], with a `Host` header
 * added to requests.
 *
 * Copyright Fedor Indutny, 2018. Licensed under the MIT License, see `LICENSE-llhttp` in the test resources.
 */
class LlhttpSpec extends munit.FunSuite {
  private val start   = "PUT /url HTTP/1.1\r\nHost: x\r\n"
  private val chunked = s"${start}Transfer-Encoding: chunked\r\n\r\n"
  private val ok      = "HTTP/1.1 200 OK\r\n"

  Seq[(String, String, Seq[String])](
    ("Content-Length with zeroes", s"${start}Content-Length: 003\r\n\r\nabc", Seq("abc")),
    ("tabs around Content-Length", s"${start}Content-Length:\t3\t  \r\n\r\nabc", Seq("abc")),
    ("tabs around chunked", s"${start}Transfer-Encoding:\tchunked\t\r\n\r\n0\r\n\r\n", Seq("")),
    ("chunk size in lower case", s"${chunked}a\r\n0123456789\r\n0\r\n\r\n", Seq("0123456789")),
    ("chunk size in upper case", s"${chunked}A\r\n0123456789\r\n0\r\n\r\n", Seq("0123456789")),
    ("triple zero end chunk", s"${chunked}5\r\nhello\r\n6\r\n world\r\n000\r\n\r\n", Seq("hello world")),
    ("trailing headers", s"${chunked}5\r\nhello\r\n0\r\nVary: *\r\nContent-Type: text/plain\r\n\r\n", Seq("hello")),
    ("chunk extensions", s"${chunked}5;ilovew3;another=withvalue\r\nhello\r\n0\r\n\r\n", Seq("hello")),
    ("chunk extensions quoting", s"""${chunked}5;a="I \\"love\\"; \\\\x";b\r\nhello\r\n0\r\n\r\n""", Seq("hello")),
    (
      "pipelining",
      s"${start}Content-Length: 3\r\n\r\nAAA\r\n${start}Content-Length: 4\r\n\r\nBBBB\r\n${start}Content-Length: 0\r\n\r\n",
      Seq("AAA", "BBBB", "")
    ),
    ("data after Connection: close", s"${start}Connection: close\r\n\r\nGET / HTTP/1.1\r\n\r\n", Seq("")),
    ("extended characters", "GET / HTTP/1.1\r\nHost: x\r\nTest: D\u00fcsseldorf\r\n\r\n", Seq("")),
    ("quotes in the target", "GET /with_\"lovely\"_quotes?foo=\\\"bar\\\" HTTP/1.1\r\nHost: x\r\n\r\n", Seq("")),
    ("absolute target", "GET http://a%12:b!&*$@hypnotoad.org:1234/toto HTTP/1.1\r\nHost: x\r\n\r\n", Seq(""))
  ).foreach { case (name, text, bodies) =>
    test(s"request: $name") {
      MemoryConnection.cutEverywhere(text)(connection => assertEquals(serve(connection), bodies))
    }
  }

  Seq(
    "CR in a value"                       -> s"${start}Connection: keep\ralive\r\n\r\n",
    "CR in a name"                        -> s"${start}Content\rLength: 003\r\n\r\nabc",
    "CR between headers"                  -> s"${start}Foo: 1\rBar: 2\r\n\r\n",
    "CR after an empty header"            -> s"${start}x:\rTransfer-Encoding: chunked\r\n\r\n1\r\nA\r\n0\r\n\r\n",
    "LF between headers"                  -> s"${start}x:x\nTransfer-Encoding: chunked\r\n\r\n1\r\nA\r\n0\r\n\r\n",
    "LF after an empty header"            -> s"${start}x:\nTransfer-Encoding: chunked\r\n\r\n1\r\nA\r\n0\r\n\r\n",
    "CR instead of CRLF before the body"  -> s"${start}Content-Length: 3\r\n\rabc",
    "dummy characters after the headers"  -> s"$start\rZGET /evil: HTTP/1.1\r\nHost: a\r\n\r\n",
    "space before the colon"              -> s"${start}Content-Length : 4\r\n\r\nabcd",
    "space before a header"               -> s"${start}Foo: bar\r\n Content-Length: 38\r\n\r\n",
    "folded name"                         -> s"${start}name\r\n : value\r\n\r\n",
    "invalid name"                        -> s"${start}Fo@: Failure\r\n\r\n",
    "empty name"                          -> s"${start}: Bar\r\n\r\n",
    "control character in a value"        -> s"${start}Header1: hello\u000cworld\r\n\r\n",
    "value of control characters"         -> s"${start}Header1: \u000c\r\n\r\n",
    "only LFs"                            -> "GET / HTTP/1.1\nHost: x\n\n",
    "space in the target"                 -> "GET /foo bar/ HTTP/1.1\r\nHost: x\r\n\r\n",
    "UTF-8 in the target"                 -> "GET /\u00ce\u00b4/pope?q=1 HTTP/1.1\r\nHost: x\r\n\r\n",
    "other protocol"                      -> "GET /music IHTTP/1.0\r\nHost: x\r\n\r\n",
    "empty Content-Length"                -> s"${start}Content-Length:\r\n\r\n",
    "space in Content-Length"             -> s"${start}Content-Length: 4 2\r\n\r\n",
    "Content-Length overflow"             -> s"${start}Content-Length: 1000000000000000000000\r\n\r\n",
    "duplicate Content-Length"            -> s"${start}Content-Length: 1\r\nContent-Length: 2\r\n\r\n",
    "identity with Content-Length"        -> s"${start}Content-Length: 1\r\nTransfer-Encoding: identity\r\n\r\n",
    "empty coding with Content-Length"    -> s"${start}Transfer-Encoding:\r\nContent-Length: 5\r\n\r\nhello",
    "unknown coding"                      -> s"${start}Transfer-Encoding: pigeons\r\n\r\n",
    "chunked before another coding"       -> s"${start}Transfer-Encoding: chunked\t, deflate\r\n\r\nWorld",
    "chunked and a second coding header"  -> s"${start}Transfer-Encoding: chunked\r\nTransfer-Encoding: deflate\r\n\r\n",
    "chunkedchunked"                      -> s"${start}Transfer-Encoding: chunkedchunked\r\n\r\n0\r\n\r\n",
    "missing last chunk"                  -> s"${chunked}3\r\nfoo\r\n\r\n",
    "space and LF after the chunk size"   -> s"${chunked}3 \n  \r\nfoo\r\n\r\n",
    "space after the chunk size"          -> s"${chunked}a \r\n0123456789\r\n0\r\n\r\n",
    "CR after the chunk size"             -> s"${chunked}5\r\r;ABCD\r\n34\r\nE\r\n0\r\n\r\n",
    "chunk data without CRLF"             -> s"${chunked}5\r\nABCDE0\r\n\r\n",
    "no semicolon before chunk extension" -> s"${chunked}2 erfrferferf\r\naa\r\n0 rrrr\r\n\r\n",
    "no extension after the semicolon"    -> s"${chunked}2;\r\naa\r\n0\r\n\r\n"
  ).foreach { case (name, text) =>
    test(s"refused request: $name") {
      assertEquals(intercept[HttpException](serve(new MemoryConnection(text))).status, StatusCode.BadRequest)
    }
  }

  Seq(
    ("no reason", "HTTP/1.1 200\r\nContent-Length: 2\r\n\r\nOK", "OK"),
    ("reason with special characters", "HTTP/1.1 500 Ori\u00ebntatieprobleem\r\n\r\n", ""),
    ("no body length", s"${ok}Content-Type: text/plain\r\n\r\nhello world", "hello world"),
    ("data after Connection: close", s"${ok}Content-Length: 5\r\nConnection: close\r\n\r\n2ad731e3", "2ad73"),
    ("no Content-Length with 204", "HTTP/1.1 204 No content\r\n\r\nHTTP/1.1 200 OK", ""),
    ("early hints", s"HTTP/1.1 103 Early Hints\r\nLink: a\r\n\r\n${ok}Content-Length: 2\r\n\r\nOK", "OK"),
    ("101 with Content-Length", "HTTP/1.1 101 A\r\nUpgrade: h2c\r\nContent-Length: 4\r\n\r\nbodyproto", "bodyproto")
  ).foreach { case (name, text, body) =>
    test(s"response: $name") {
      MemoryConnection.cutEverywhere(text)(connection => assertEquals(receive(connection), body))
    }
  }

  Seq(
    "incomplete protocol"              -> "HTP/1.1 200 OK\r\n\r\n",
    "extra digit in the major version" -> "HTTP/01.1 200 OK\r\n\r\n",
    "extra digit in the minor version" -> "HTTP/1.01 200 OK\r\n\r\n",
    "invalid version"                  -> "HTTP/5.6 200 OK\r\n\r\n",
    "tab after the version"            -> "HTTP/1.1\t200 OK\r\n\r\n",
    "CR before the response"           -> s"\r$ok\r\n",
    "CR after the status line"         -> "HTTP/1.1 200 OK\r\rContent-Length: 4\r\n\r\nEvil",
    "two spaces before the status"     -> "HTTP/1.1  200 OK\r\n\r\n",
    "status of one digit"              -> "HTTP/1.1 2 OK\r\n\r\n",
    "only LFs"                         -> "HTTP/1.1 200 OK\nContent-Length: 0\n\n",
    "space in a header name"           -> s"${ok}en-US Content-Type: text/xml\r\n\r\n",
    "empty Transfer-Encoding"          -> s"${ok}Transfer-Encoding:\r\nContent-Length: 5\r\n\r\nhello",
    "trailing space after chunk size"  -> s"${ok}Transfer-Encoding: chunked\r\n\r\n2  \r\nab\r\n0  \r\n\r\n"
  ).foreach { case (name, text) =>
    test(s"refused response: $name") {
      intercept[HttpException](receive(new MemoryConnection(text)))
    }
  }

  /** Answers every request and returns the bodies. */
  private def serve(connection: MemoryConnection): Seq[String] = {
    val http = new HttpServerConnection(connection)
    Iterator
      .continually(http.readRequest())
      .takeWhile(_.isDefined)
      .flatten
      .map { request =>
        val body = new String(readAll(request.body), ISO_8859_1)
        http.writeResponse(ResponseHead(StatusCode.Ok))
        body
      }
      .toList
  }

  /** Returns the body of the response to a request. */
  private def receive(connection: MemoryConnection): String = {
    val http = new HttpClientConnection(connection)
    http.writeRequest(RequestHead(Method.GET, "/", Seq(Header("Host", "x"))))
    new String(readAll(http.readResponse().body), ISO_8859_1)
  }
}
