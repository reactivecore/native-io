package net.reactivecore.nativeio.http.message

import sttp.model.{Header, Headers}

import net.reactivecore.nativeio.http.HttpVersion

class FramingSpec extends munit.FunSuite {
  test("HTTP/1.1 keeps the connection unless close is among the options") {
    assert(Framing.keepsConnection(headers(), HttpVersion.Http11))
    assert(Framing.keepsConnection(headers("Connection" -> "closed"), HttpVersion.Http11))
    assert(!Framing.keepsConnection(headers("Connection" -> "a, Close"), HttpVersion.Http11))
    assert(!Framing.keepsConnection(headers("Connection" -> "a", "connection" -> "close"), HttpVersion.Http11))
  }

  test("HTTP/1.0 never keeps the connection") {
    assert(!Framing.keepsConnection(headers("Connection" -> "keep-alive"), HttpVersion.Http10))
  }

  test("only HTTP/1.1 clients wait for 100 Continue") {
    val expecting = headers("Expect" -> "100-Continue")
    assert(Framing.expectsContinue(expecting, HttpVersion.Http11))
    assert(!Framing.expectsContinue(expecting, HttpVersion.Http10))
    assert(!Framing.expectsContinue(headers(), HttpVersion.Http11))
  }

  test("header for each body length") {
    assertEquals(Framing.header(BodyLength.Fixed(5)), Some(Header("Content-Length", "5")))
    assertEquals(Framing.header(BodyLength.Chunked), Some(Header("Transfer-Encoding", "chunked")))
    assertEquals(Framing.header(BodyLength.UntilEnd), None)
  }

  test("length declared for a message to send") {
    assertEquals(Framing.declaredLength(headers()), None)
    assertEquals(Framing.declaredLength(headers("content-length" -> "5")), Some(5L))
    intercept[IllegalArgumentException](Framing.declaredLength(headers("Content-Length" -> "-5")))
    intercept[IllegalArgumentException](Framing.declaredLength(headers("Transfer-Encoding" -> "chunked")))
  }

  private def headers(entries: (String, String)*): Headers = {
    Headers(entries.map { case (name, value) => Header(name, value) })
  }
}
