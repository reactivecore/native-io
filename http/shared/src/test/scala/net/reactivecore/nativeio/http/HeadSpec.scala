package net.reactivecore.nativeio.http

import sttp.model.{Header, Method, StatusCode}

class HeadSpec extends munit.FunSuite {

  test("renders heads as their start line and headers, without secrets") {
    val request  = RequestHead(Method.GET, "/a?b", Seq(Header("Host", "x"), Header("Authorization", "secret")))
    val response = ResponseHead(StatusCode.Ok, Seq(Header("Set-Cookie", "secret")))
    assertEquals(request.toString, "GET /a?b HTTP/1.1 [Host: x, Authorization: ***]")
    assertEquals(response.toString, "HTTP/1.1 200 [Set-Cookie: ***]")
    assertEquals(ResponseHead(StatusCode.NoContent).toString, "HTTP/1.1 204")
  }
}
