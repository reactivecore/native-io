package net.reactivecore.nativeio.http

import java.io.EOFException

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.TestConnections.{readAll, writeAll}

class HttpClientConnectionSpec extends munit.FunSuite {
  private val host = Seq(Header("Host", "x"))
  private val get  = RequestHead(Method.GET, "/", host)
  private val post = RequestHead(Method.POST, "/", host)

  test("sends several requests on one connection, with responses in pieces of any size") {
    val text = "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello" +
      "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nworld\r\n0\r\n\r\n" +
      "HTTP/1.1 204 No Content\r\n\r\n" + "HTTP/1.1 200 OK\r\n\r\nrest"
    MemoryConnection.cutEverywhere(text) { connection =>
      val http = new HttpClientConnection(connection)
      assertEquals((1 to 4).map(_ => exchange(http, get)), Seq("hello", "world", "", "rest"))
      assert(!http.isReusable)
    }
  }

  test("writes requests") {
    assertEquals(sent(_.writeRequest(get)), "GET / HTTP/1.1\r\nHost: x\r\n\r\n")
    assertEquals(sent(_.writeRequest(post)), "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n")
    assertEquals(
      sent(_.writeRequest(post, "hello".getBytes)),
      "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nhello"
    )
    assertEquals(
      sent { http =>
        val writer = http.startRequest(post)
        writeAll(writer, "hello".getBytes)
        writer.finish(Seq(Header("A", "b")))
      },
      "POST / HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\nA: b\r\n\r\n"
    )
  }

  test("finds no body in the response to HEAD") {
    val http = client("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nHTTP/1.1 404 \r\nContent-Length: 0\r\n\r\n")
    assertEquals(exchange(http, get.copy(method = Method.HEAD)), "")
    http.writeRequest(get)
    assertEquals(http.readResponse().head.status, StatusCode.NotFound)
  }

  test("skips interim responses") {
    val http = client(
      "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 103 Early Hints\r\nLink: a\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
    )
    assertEquals(exchange(http, get), "ok")
  }

  test("hands over the connection after 101") {
    val http     = client("HTTP/1.1 101 Switching Protocols\r\nUpgrade: x\r\n\r\nother")
    http.writeRequest(get)
    val response = http.readResponse()
    assertEquals(response.head.status, StatusCode.SwitchingProtocols)
    assertEquals(new String(readAll(response.body)), "other")
    assert(!http.isReusable)
  }

  test("refuses another request until the response is read to its end") {
    val http     = client("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello")
    http.writeRequest(get)
    intercept[IllegalStateException](http.writeRequest(get))
    val response = http.readResponse()
    intercept[IllegalStateException](http.writeRequest(get))
    readAll(response.body)
    assert(http.isReusable)
  }

  test("accepts a response before the request is complete") {
    val http   = client("HTTP/1.1 413 \r\nContent-Length: 0\r\n\r\n")
    val writer = http.startRequest(post)
    assertEquals(http.readResponse().head.status, StatusCode.PayloadTooLarge)
    assert(!http.isReusable)
    writer.finish()
    assert(http.isReusable)
  }

  test("is not reusable when either side closes the connection") {
    Seq("HTTP/1.1 200 OK\r\nConnection: close\r\n", "HTTP/1.0 200 OK\r\n").foreach { text =>
      val http = client(s"${text}Content-Length: 0\r\n\r\n")
      exchange(http, get)
      assert(!http.isReusable)
    }
    val http = client("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n")
    exchange(http, get.copy(headers = host :+ Header("Connection", "close")))
    assert(!http.isReusable)
  }

  test("fails for a missing or malformed response, for good") {
    val ended     = client("")
    ended.writeRequest(get)
    intercept[EOFException](ended.readResponse())
    val malformed = client("HTTP/1.1 abc\r\n\r\nHTTP/1.1 200 OK\r\n\r\n")
    malformed.writeRequest(get)
    intercept[HttpException](malformed.readResponse())
    assert(!malformed.isReusable)
    intercept[IllegalStateException](malformed.readResponse())
  }

  test("sends nothing for an invalid request") {
    val requests = Seq(
      RequestHead(Method.POST, "/"),
      post.copy(headers = host ++ host),
      post.copy(headers = host :+ Header("Content-Length", "4")),
      post.copy(headers = host :+ Header("Transfer-Encoding", "chunked"))
    )
    val text     = sent { http =>
      requests.foreach(head => intercept[IllegalArgumentException](http.writeRequest(head, "hello".getBytes)))
      intercept[IllegalArgumentException](http.startRequest(post.copy(version = HttpVersion.Http10)))
      http.writeRequest(get)
    }
    assertEquals(text, "GET / HTTP/1.1\r\nHost: x\r\n\r\n")
  }

  private def client(received: String): HttpClientConnection = new HttpClientConnection(new MemoryConnection(received))

  /** Sends a request and returns the body of the response. */
  private def exchange(http: HttpClientConnection, head: RequestHead): String = {
    http.writeRequest(head)
    new String(readAll(http.readResponse().body))
  }

  /** Returns what `body` sends. */
  private def sent(body: HttpClientConnection => Unit): String = {
    val connection = new MemoryConnection()
    body(new HttpClientConnection(connection))
    connection.written
  }
}
