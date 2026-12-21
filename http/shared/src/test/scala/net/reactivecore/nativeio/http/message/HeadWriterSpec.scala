package net.reactivecore.nativeio.http.message

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpVersion, MemoryConnection, RequestHead, ResponseHead}

class HeadWriterSpec extends munit.FunSuite {
  test("writes a request head") {
    val head = RequestHead(Method.GET, "/a", Seq(Header("Host", "x"), Header("A", "é")))
    assertEquals(written(_.writeText(HeadWriter.renderRequest(head))), "GET /a HTTP/1.1\r\nHost: x\r\nA: é\r\n\r\n")
  }

  test("writes a response head without a reason") {
    val head = ResponseHead(StatusCode.Ok, Seq(Header("A", "b")), HttpVersion.Http10)
    assertEquals(written(HeadWriter.writeResponse(_, head)), "HTTP/1.0 200 \r\nA: b\r\n\r\n")
  }

  test("writes the last chunk") {
    assertEquals(written(HeadWriter.writeLastChunk(_, Nil)), "0\r\n\r\n")
    assertEquals(written(HeadWriter.writeLastChunk(_, Seq(Header("A", "b")))), "0\r\nA: b\r\n\r\n")
  }

  test("refuses invalid requests, writing nothing") {
    Seq(
      RequestHead(Method("GET /"), "/"),
      RequestHead(Method.GET, "/a b"),
      RequestHead(Method.GET, "")
    ).foreach(head => assertRefused(_.writeText(HeadWriter.renderRequest(head))))
  }

  test("refuses invalid status codes, writing nothing") {
    Seq(99, 1000).foreach(code => assertRefused(HeadWriter.writeResponse(_, ResponseHead(StatusCode(code)))))
  }

  test("refuses invalid headers, writing nothing") {
    Seq(
      Header("A", "b\r\nC: d"),
      Header("A", "b\nC: d"),
      Header("A", "€"),
      Header("A: b\r\nC", "d"),
      Header("", "a")
    ).foreach { header =>
      assertRefused(_.writeText(HeadWriter.renderRequest(RequestHead(Method.GET, "/", Seq(header)))))
      assertRefused(HeadWriter.writeResponse(_, ResponseHead(StatusCode.Ok, Seq(header))))
      assertRefused(HeadWriter.writeLastChunk(_, Seq(header)))
    }
  }

  private def assertRefused(write: MessageOutput => Unit): Unit = {
    assertEquals(written(output => intercept[IllegalArgumentException](write(output))), "")
  }

  private def written(write: MessageOutput => Any): String = {
    val connection = new MemoryConnection()
    val output     = new MessageOutput(connection)
    write(output)
    output.flush()
    connection.written
  }
}
