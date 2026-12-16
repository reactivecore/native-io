package net.reactivecore.nativeio.tapir

import java.io.ByteArrayInputStream

import io.circe.Codec
import sttp.model.{Header, Method, StatusCode}
import sttp.tapir._
import sttp.tapir.json.circe._
import sttp.tapir.server.model.EndpointExtensions._

import net.reactivecore.nativeio.tapir.TapirTestServers._

class TapirBodySpec extends munit.FunSuite {
  import TapirBodySpec.Item

  private val endpoints = List(
    endpoint.post.in("text").in(stringBody).out(stringBody).handleSuccess(_.toUpperCase),
    endpoint.post
      .in("json")
      .in(jsonBody[Item])
      .out(jsonBody[Item])
      .handleSuccess(item => item.copy(count = item.count + 1)),
    endpoint.post.in("bytes").in(byteArrayBody).out(byteArrayBody).handleSuccess(_.reverse),
    endpoint.post
      .in("form")
      .in(formBody[Map[String, String]])
      .out(stringBody)
      .handleSuccess(_.toList.sorted.map { case (k, v) => s"$k=$v" }.mkString(";")),
    endpoint.post
      .in("stream")
      .in(inputStreamBody)
      .out(inputStreamBody)
      .handleSuccess(in => new ByteArrayInputStream(in.readAllBytes().reverse)),
    endpoint.post.in("small").maxRequestBodyLength(4).in(stringBody).out(stringBody).handleSuccess(identity),
    endpoint.get.in("unchanged").out(statusCode(StatusCode.NotModified)).out(stringBody).handleSuccess(_ => "")
  )

  test("reads and writes text, JSON, bytes, forms and streams") {
    withEndpoints(endpoints) { server =>
      assertEquals(send(server, Method.POST, "/text", body = "hello").body, "HELLO")
      val json   = send(
        server,
        Method.POST,
        target = "/json",
        headers = Seq(Header("Content-Type", "application/json")),
        body = """{"name":"a","count":1}"""
      )
      assertEquals(json.body, """{"name":"a","count":2}""")
      assertEquals(json.header("Content-Type"), Some("application/json"))
      assertEquals(send(server, Method.POST, "/bytes", body = "abc").body, "cba")
      val form   = Seq(Header("Content-Type", "application/x-www-form-urlencoded"))
      assertEquals(send(server, Method.POST, target = "/form", headers = form, body = "b=2&a=x%20y").body, "a=x y;b=2")
      val stream = send(server, Method.POST, "/stream", body = "stream")
      assertEquals(stream.body, "maerts")
      assertEquals(stream.header("Transfer-Encoding"), Some("chunked"))
    }
  }

  test("declares the length of a body held in memory, unless the status has no body") {
    withEndpoints(endpoints) { server =>
      assertEquals(send(server, Method.POST, "/text", body = "hello").header("Content-Length"), Some("5"))
      val unchanged = send(server, Method.GET, "/unchanged")
      assertEquals((unchanged.status, unchanged.header("Content-Length")), (StatusCode.NotModified, None))
    }
  }

  test("refuses a body above the limit of its endpoint with 413") {
    withEndpoints(endpoints) { server =>
      assertEquals(send(server, Method.POST, "/small", body = "1234").status, StatusCode.Ok)
      assertEquals(send(server, Method.POST, "/small", body = "12345").status, StatusCode.PayloadTooLarge)
    }
  }
}

object TapirBodySpec {

  /** A JSON value. */
  final case class Item(name: String, count: Int) derives Codec.AsObject, Schema
}
