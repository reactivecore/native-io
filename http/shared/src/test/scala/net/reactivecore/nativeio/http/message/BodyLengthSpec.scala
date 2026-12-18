package net.reactivecore.nativeio.http.message

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, HttpLimits, HttpVersion, RequestHead, ResponseHead}

class BodyLengthSpec extends munit.FunSuite {
  test("finds the length of a request body") {
    assertEquals(requestLength(), BodyLength.Fixed(0))
    assertEquals(requestLength("content-length" -> "010"), BodyLength.Fixed(10))
    assertEquals(requestLength("Transfer-Encoding" -> "Chunked"), BodyLength.Chunked)
  }

  test("refuses ambiguous lengths") {
    Seq(
      Seq("Content-Length"    -> "5", "Content-Length"          -> "5"),
      Seq("Content-Length"    -> "5, 5"),
      Seq("Content-Length"    -> "+5"),
      Seq("Content-Length"    -> ""),
      Seq("Content-Length"    -> "1234567890123456789"),
      Seq("Content-Length"    -> "5", "Transfer-Encoding"       -> "chunked"),
      Seq("Transfer-Encoding" -> ""),
      Seq("Transfer-Encoding" -> "gzip"),
      Seq("Transfer-Encoding" -> "chunked, gzip"),
      Seq("Transfer-Encoding" -> "chunked", "Transfer-Encoding" -> "chunked"),
      Seq("Transfer-Encoding" -> "chunked,")
    ).foreach { headers =>
      assertEquals(intercept[HttpException](requestLength(headers*)).status, StatusCode.BadRequest, headers)
    }
  }

  test("refuses codings besides chunked, and any coding for HTTP/1.0") {
    val gzip = intercept[HttpException](requestLength("Transfer-Encoding" -> "gzip, chunked"))
    assertEquals(gzip.status, StatusCode.NotImplemented)
    val old  = RequestHead(Method.POST, "/", Seq(Header("Transfer-Encoding", "chunked")), HttpVersion.Http10)
    intercept[HttpException](BodyLength.ofRequest(old, HttpLimits()))
  }

  test("refuses a length beyond the limit") {
    val limits = HttpLimits(maxBodyBytes = Some(15))
    assertEquals(requestLength(limits, "Content-Length" -> "15"), BodyLength.Fixed(15))
    val status = intercept[HttpException](requestLength(limits, "Content-Length" -> "16")).status
    assertEquals(status, StatusCode.PayloadTooLarge)
  }

  test("finds the length of a response body") {
    val five = Seq(Header("Content-Length", "5"))
    assertEquals(responseLength(Method.GET, StatusCode.Ok, five), BodyLength.Fixed(5))
    assertEquals(responseLength(Method.GET, StatusCode.Ok, Nil), BodyLength.UntilEnd)
    assertEquals(responseLength(Method.HEAD, StatusCode.Ok, five), BodyLength.Fixed(0))
    assertEquals(responseLength(Method.GET, StatusCode.NoContent, Nil), BodyLength.Fixed(0))
    assertEquals(responseLength(Method.GET, StatusCode.NotModified, five), BodyLength.Fixed(0))
    assertEquals(responseLength(Method.GET, StatusCode.SwitchingProtocols, Nil), BodyLength.UntilEnd)
    assertEquals(responseLength(Method.CONNECT, StatusCode.Ok, Nil), BodyLength.UntilEnd)
  }

  private def requestLength(headers: (String, String)*): BodyLength = requestLength(HttpLimits(), headers*)

  private def requestLength(limits: HttpLimits, headers: (String, String)*): BodyLength = {
    BodyLength.ofRequest(RequestHead(Method.POST, "/", headers.map { case (n, v) => Header(n, v) }), limits)
  }

  private def responseLength(method: Method, status: StatusCode, headers: Seq[Header]): BodyLength = {
    BodyLength.ofResponse(method, ResponseHead(status, headers), HttpLimits())
  }
}
