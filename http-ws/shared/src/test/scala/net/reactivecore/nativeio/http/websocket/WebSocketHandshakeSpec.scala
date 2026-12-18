package net.reactivecore.nativeio.http.websocket

import java.nio.charset.StandardCharsets.ISO_8859_1

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, HttpVersion, MemoryConnection, RequestHead, ResponseHead}

class WebSocketHandshakeSpec extends munit.FunSuite {
  private val (request, key) = WebSocketHandshake.request("x", "/chat", Seq("v2", "v1"))

  test("hashes with SHA-1 as the samples of FIPS 180 do") {
    val samples = Seq(
      ""                                                         -> "da39a3ee5e6b4b0d3255bfef95601890afd80709",
      "abc"                                                      -> "a9993e364706816aba3e25717850c26c9cd0d89d",
      "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq" -> "84983e441c3bd26ebaae4aa1f95129e5e54670f1"
    )
    samples.foreach { case (message, hash) =>
      assertEquals(Sha1.hash(message.getBytes(ISO_8859_1)).map(b => f"${b & 0xff}%02x").mkString, hash)
    }
  }

  test("computes the accept value of RFC 6455's sample") {
    assertEquals(WebSocketHandshake.acceptValue("dGhlIHNhbXBsZSBub25jZQ=="), "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=")
  }

  test("accepts the request of a client with the chosen subprotocol, which the client verifies") {
    val response = accepted(WebSocketHandshake.accept(request, _.lastOption))
    assertEquals(response.status, StatusCode.SwitchingProtocols)
    assertEquals(WebSocketHandshake.verify(response, key, Seq("v2", "v1")), Some("v1"))
  }

  test("refuses invalid requests with 400, and other versions with 426 and the supported one") {
    val invalid = Seq(
      request.copy(method = Method.POST),
      request.copy(version = HttpVersion.Http10),
      replaced("Upgrade", None),
      replaced("Connection", Some("keep-alive")),
      replaced("Sec-WebSocket-Key", None),
      replaced("Sec-WebSocket-Key", Some("c2hvcnQ=")),
      replaced("Content-Length", Some("5")),
      replaced("Transfer-Encoding", Some("chunked"))
    )
    invalid.foreach(head =>
      assertEquals(WebSocketHandshake.accept(head), HandshakeAnswer.Refused(ResponseHead(StatusCode.BadRequest)))
    )
    assertEquals(
      WebSocketHandshake.accept(replaced("Sec-WebSocket-Version", Some("8"))),
      HandshakeAnswer.Refused(ResponseHead(StatusCode.UpgradeRequired, Seq(Header("Sec-WebSocket-Version", "13"))))
    )
  }

  test("refuses to choose a subprotocol the client did not offer") {
    intercept[IllegalArgumentException](WebSocketHandshake.accept(request, _ => Some("v3")))
  }

  test("a client refuses a response that does not open the WebSocket") {
    val response = accepted(WebSocketHandshake.accept(request))
    val refusals = Seq(
      ResponseHead(StatusCode.Forbidden),
      response.copy(headers = response.headers.filterNot(_.is("Sec-WebSocket-Accept"))),
      response.copy(headers = response.headers :+ Header("Sec-WebSocket-Protocol", "v3"))
    )
    refusals.foreach(response => intercept[HttpException](WebSocketHandshake.verify(response, key, Seq("v1"))))
  }

  test("a client closes the connection when the server does not open the WebSocket") {
    val connection = new MemoryConnection("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
    intercept[HttpException](WebSocket.connect(connection, "x", "/chat"))
    assert(connection.isClosed)
  }

  /** The response of an accepting `answer`. */
  private def accepted(answer: HandshakeAnswer): ResponseHead = answer match {
    case HandshakeAnswer.Accepted(response) => response
    case refused                            => fail(s"Not accepted: $refused")
  }

  /** The client's request with the header `name` set to `value`, or without it. */
  private def replaced(name: String, value: Option[String]): RequestHead = {
    request.copy(headers = request.headers.filterNot(_.is(name)) ++ value.map(Header(name, _)))
  }
}
