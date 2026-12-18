package net.reactivecore.nativeio.http

import java.io.{EOFException, IOException}
import java.net.SocketTimeoutException
import scala.util.Using

import sttp.model.{Header, StatusCode}

import net.reactivecore.nativeio.Fork
import net.reactivecore.nativeio.TestConnections.{readAll, readByte, readExactly, writeAll}

class HttpServerConnectionSpec extends munit.FunSuite {
  private val get  = "GET / HTTP/1.1\r\nHost: x\r\n\r\n"
  private val post = "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nhello"
  private val ok   = ResponseHead(StatusCode.Ok)

  test("serves several requests on one connection, in pieces of any size") {
    val text = s"$post\r\n${get}POST / HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nworld\r\n0\r\n\r\n"
    MemoryConnection.cutEverywhere(text) { connection =>
      assertEquals(serve(connection), Seq("hello", "", "world"))
    }
  }

  test("skips a body the handler did not read") {
    val http = new HttpServerConnection(new MemoryConnection(post + get), HttpLimits(maxDrainBytes = 5))
    http.readRequest()
    http.writeResponse(ok)
    assertEquals(http.readRequest().map(_.head.method.method), Some("GET"))
  }

  test("goes on after timeouts in a body and while skipping the rest of it") {
    val connection = new MemoryConnection(post.dropRight(3), "l", "lo", get)
    val http       = new HttpServerConnection(connection)
    val body       = http.readRequest().get.body
    assertEquals(new String(readExactly(body, 2)), "he")
    connection.timeOutNextRead()
    intercept[SocketTimeoutException](readByte(body))
    assertEquals(readByte(body), 'l'.toByte)
    http.writeResponse(ok)
    connection.timeOutNextRead()
    intercept[SocketTimeoutException](http.readRequest())
    assertEquals(http.readRequest().map(_.head.method.method), Some("GET"))
  }

  test("ends the connection when too much of the body is unread") {
    val http = new HttpServerConnection(new MemoryConnection(post + get), HttpLimits(maxDrainBytes = 4))
    http.readRequest()
    http.writeResponse(ok)
    assert(http.readRequest().isEmpty)
    assert(!http.isReusable)
  }

  test("closes the underlying connection") {
    val connection = new MemoryConnection()
    Using.resource(new HttpServerConnection(connection))(_ => assert(!connection.isClosed))
    assert(connection.isClosed)
  }

  test("writes complete responses") {
    assertEquals(response(get)(_.writeResponse(ok, "hello".getBytes)), "200 \r\nContent-Length: 5\r\n\r\nhello")
    assertEquals(response(get)(_.writeResponse(ok)), "200 \r\nContent-Length: 0\r\n\r\n")
  }

  test("writes responses piece by piece") {
    val sized = ok.copy(headers = Seq(Header("content-length", "5")))
    assertEquals(response(get)(stream(_, sized)), "200 \r\ncontent-length: 5\r\n\r\nhello")
    assertEquals(
      response(get)(stream(_, ok)),
      "200 \r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n"
    )
    assertEquals(
      response("GET / HTTP/1.0\r\n\r\n")(stream(_, ok)),
      "200 \r\nConnection: close\r\n\r\nhello"
    )
  }

  test("leaves out bodies that a response must not have") {
    val head      = "HEAD / HTTP/1.1\r\nHost: x\r\n\r\n"
    val sized     = Seq(Header("Content-Length", "7"))
    assertEquals(response(head)(_.writeResponse(ok.copy(headers = sized))), "200 \r\nContent-Length: 7\r\n\r\n")
    assertEquals(response(head)(stream(_, ok)), "200 \r\n\r\n")
    val noContent = ResponseHead(StatusCode.NoContent, sized)
    assertEquals(response(get)(_.writeResponse(noContent, "hello".getBytes)), "204 \r\n\r\n")
  }

  test("sends 100 Continue before the first read of the body") {
    val connection = new MemoryConnection(post.replace("\r\n\r\n", "\r\nExpect: 100-continue\r\n\r\n") + get)
    val http       = new HttpServerConnection(connection)
    val request    = http.readRequest().get
    assertEquals(connection.written, "")
    assertEquals(new String(readAll(request.body)), "hello")
    assertEquals(connection.written, "HTTP/1.1 100 \r\n\r\n")
    http.writeResponse(ok)
    assert(http.readRequest().isDefined)
  }

  test("sends 100 Continue before a streamed response, whose body can still be read") {
    val connection = new MemoryConnection(post.replace("\r\n\r\n", "\r\nExpect: 100-continue\r\n\r\n") + get)
    val http       = new HttpServerConnection(connection)
    val request    = http.readRequest().get
    val writer     = http.startResponse(ok)
    assertEquals(connection.written, "HTTP/1.1 100 \r\n\r\n")
    writeAll(writer, readAll(request.body))
    writer.finish()
    val response   = "HTTP/1.1 200 \r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n"
    assertEquals(connection.written, "HTTP/1.1 100 \r\n\r\n" + response)
    assert(http.readRequest().isDefined)
  }

  test("closes when the body was never asked for") {
    val text = post.replace("\r\n\r\n", "\r\nExpect: 100-continue\r\n\r\n")
    assertEquals(
      response(text) { http =>
        http.writeResponse(ok)
        assert(!http.isReusable)
      },
      "200 \r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
    )
  }

  test("closes when client or handler ask for it, and for HTTP/1.0") {
    val close = "200 \r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
    Seq("GET / HTTP/1.1\r\nHost: x\r\nConnection: a, Close\r\n\r\n", "GET / HTTP/1.0\r\n\r\n").foreach { text =>
      assertEquals(response(text)(_.writeResponse(ok)), close)
    }
    val http  = new HttpServerConnection(new MemoryConnection(get + get))
    http.readRequest()
    http.writeResponse(ok.copy(headers = Seq(Header("connection", "close"))))
    assert(http.readRequest().isEmpty)
  }

  test("answers a refused request and ends the connection") {
    val connection = new MemoryConnection("GET / HTTP/1.1\r\n\r\n" + get)
    val http       = new HttpServerConnection(connection)
    val refused    = intercept[HttpException](http.readRequest())
    http.writeResponse(ResponseHead(refused.status))
    assertEquals(connection.written, "HTTP/1.1 400 \r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
    assert(http.readRequest().isEmpty)
  }

  test("answers a refused request in the version and for the method of the client") {
    Seq("GET / HTTP/1.0\r\n" -> "hello", "HEAD / HTTP/1.1\r\n" -> "", "GET /\r\n" -> "hello").foreach {
      case (requestLine, body) =>
        val connection = new MemoryConnection(s"${requestLine}malformed\r\n\r\n")
        val http       = new HttpServerConnection(connection)
        intercept[HttpException](http.readRequest())
        stream(http, ResponseHead(StatusCode.BadRequest))
        assertEquals(connection.written, s"HTTP/1.1 400 \r\nConnection: close\r\n\r\n$body")
    }
  }

  test("refuses to open a tunnel") {
    val text = response("CONNECT x:443 HTTP/1.1\r\nHost: x\r\n\r\n") { http =>
      intercept[IllegalArgumentException](http.writeResponse(ok))
      http.writeResponse(ResponseHead(StatusCode.MethodNotAllowed))
    }
    assertEquals(text, "405 \r\nContent-Length: 0\r\n\r\n")
  }

  test("switches protocols with the bytes after the request, in pieces of any size") {
    val switch = ResponseHead(StatusCode.SwitchingProtocols, Seq(Header("Upgrade", "x")))
    MemoryConnection.cutEverywhere(s"${get}next protocol") { connection =>
      val http     = new HttpServerConnection(connection)
      http.readRequest()
      val switched = http.switchProtocols(switch)
      writeAll(switched, "answer".getBytes)
      assertEquals(new String(readAll(switched)), "next protocol")
      assertEquals(connection.written, "HTTP/1.1 101 \r\nUpgrade: x\r\n\r\nanswer")
      assertEquals(http.state, HttpServerConnection.State.Switched)
      assert(!http.isReusable)
    }
  }

  test("switches protocols only with status 101 and after the request body") {
    val http    = new HttpServerConnection(new MemoryConnection(post))
    val request = http.readRequest().get
    intercept[IllegalStateException](http.switchProtocols(ResponseHead(StatusCode.SwitchingProtocols)))
    readAll(request.body)
    intercept[IllegalArgumentException](http.switchProtocols(ok))
  }

  test("does not complete a response after an interrupted write") {
    val connection = new MemoryConnection(get + get)
    val http       = new HttpServerConnection(connection)
    http.readRequest()
    val writer     = http.startResponse(ok)
    writeAll(writer, "hello".getBytes)
    connection.interruptNextWrite()
    assert(new Fork(writer.flush()).join().left.exists(_.isInstanceOf[InterruptedException]))
    intercept[IOException](writer.finish())
    intercept[IllegalStateException](http.readRequest())
    assertEquals(connection.written, "")
  }

  test("ends the connection when the last bytes of a response fail") {
    val connection = new MemoryConnection(get + get)
    val http       = new HttpServerConnection(connection)
    http.readRequest()
    connection.interruptNextWrite()
    assert(new Fork(http.writeResponse(ok)).join().left.exists(_.isInstanceOf[InterruptedException]))
    assert(!http.isReusable)
    assertEquals(http.readRequest(), None)
  }

  test("answers a request with a refused body and ends the connection") {
    val chunked    = "POST / HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n"
    val connection = new MemoryConnection(chunked + get)
    val http       = new HttpServerConnection(connection, HttpLimits(maxBodyBytes = Some(4)))
    val request    = http.readRequest().get
    val refused    = intercept[HttpException](readAll(request.body))
    http.writeResponse(ResponseHead(refused.status))
    assertEquals(connection.written, "HTTP/1.1 413 \r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
    assert(http.readRequest().isEmpty)
  }

  test("sends nothing for an invalid response, so that another one can follow") {
    val invalid = Seq(
      ok.copy(headers = Seq(Header("A", "b\r\nC: d"))),
      ok.copy(headers = Seq(Header("Content-Length", "4"))),
      ok.copy(headers = Seq(Header("Transfer-Encoding", "chunked"))),
      ResponseHead(StatusCode.SwitchingProtocols)
    )
    val text    = response(get) { http =>
      invalid.foreach(head => intercept[IllegalArgumentException](http.writeResponse(head, "hello".getBytes)))
      http.writeResponse(ok)
    }
    assertEquals(text, "200 \r\nContent-Length: 0\r\n\r\n")
  }

  test("insists on the order of requests and responses") {
    val http   = new HttpServerConnection(new MemoryConnection(get + get))
    intercept[IllegalStateException](http.writeResponse(ok))
    http.readRequest()
    assertEquals(http.state, HttpServerConnection.State.AwaitingResponse)
    intercept[IllegalStateException](http.readRequest())
    val writer = http.startResponse(ok)
    assertEquals(http.state, HttpServerConnection.State.Responding)
    intercept[IllegalStateException](http.writeResponse(ok))
    intercept[IllegalStateException](http.readRequest())
    writer.finish()
    assertEquals(http.state, HttpServerConnection.State.AwaitingRequest)
    assert(http.readRequest().isDefined)
  }

  test("awaits the next request without consuming it, skipping the rest of the body") {
    val http = new HttpServerConnection(new MemoryConnection(post + get))
    assert(http.awaitRequest())
    val body = http.readRequest().get.body
    assertEquals(new String(readExactly(body, 2)), "he")
    assert(!http.isBodyRead)
    assert(http.awaitRequest())
    assert(http.isBodyRead)
    http.writeResponse(ok)
    assertEquals(http.readRequest().map(_.head.method.method), Some("GET"))
    http.writeResponse(ok)
    assert(!http.awaitRequest())
  }

  test("ends the connection after the next response when the server asks for it") {
    val http = new HttpServerConnection(new MemoryConnection(get + get))
    http.readRequest()
    http.closeAfterResponse()
    http.writeResponse(ok)
    assert(!http.isReusable)
    assert(http.readRequest().isEmpty)
  }

  test("fails when the connection ends within a request") {
    val http = new HttpServerConnection(new MemoryConnection(post.dropRight(1)))
    intercept[EOFException](readAll(http.readRequest().get.body))
  }

  /** Answers every request and returns the bodies. */
  private def serve(connection: MemoryConnection): Seq[String] = {
    val http = new HttpServerConnection(connection)
    Iterator
      .continually(http.readRequest())
      .takeWhile(_.isDefined)
      .flatten
      .map { request =>
        val body = new String(readAll(request.body))
        http.writeResponse(ok)
        body
      }
      .toList
  }

  /** Returns what `answer` sends after reading the request `text`, without the version. */
  private def response(text: String)(answer: HttpServerConnection => Unit): String = {
    val connection = new MemoryConnection(text)
    val http       = new HttpServerConnection(connection)
    http.readRequest()
    answer(http)
    connection.written.stripPrefix("HTTP/1.1 ")
  }

  private def stream(http: HttpServerConnection, head: ResponseHead): Unit = {
    val writer = http.startResponse(head)
    writeAll(writer, "hello".getBytes)
    writer.finish()
  }
}
