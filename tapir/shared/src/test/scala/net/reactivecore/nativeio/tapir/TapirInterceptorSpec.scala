package net.reactivecore.nativeio.tapir

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import scala.jdk.CollectionConverters._

import sttp.model.{Header, Method, StatusCode}
import sttp.shared.Identity
import sttp.tapir._
import sttp.tapir.server.interceptor.cors.CORSInterceptor
import sttp.tapir.server.interceptor.metrics.MetricsRequestInterceptor
import sttp.tapir.server.metrics.{EndpointMetric, Metric}

import net.reactivecore.nativeio.tapir.TapirTestServers._

class TapirInterceptorSpec extends munit.FunSuite {

  private val endpoints = List(
    endpoint.post.in("text").in(stringBody).out(stringBody).handleSuccess(identity),
    endpoint.get.in("count").in(query[Int]("n")).out(stringBody).handleSuccess(n => (n + 1).toString),
    endpoint.get.in("fail").out(stringBody).handleSuccess(_ => throw new IllegalStateException("failed"))
  )

  test("answers unknown paths with 404, other methods with 405 and undecodable input with 400") {
    withEndpoints(endpoints) { server =>
      assertEquals(send(server, Method.GET, "/count?n=1").body, "2")
      assertEquals(send(server, Method.GET, "/other").status, StatusCode.NotFound)
      assertEquals(send(server, Method.GET, "/text").status, StatusCode.MethodNotAllowed)
      assertEquals(send(server, Method.GET, "/count?n=x").status, StatusCode.BadRequest)
    }
  }

  test("answers exceptions of the server logic with 500 and logs them") {
    val logged  = new ConcurrentLinkedQueue[Throwable]()
    val log     = NativeIoSyncServerOptions.defaultServerLog.doLogExceptions((_, failure) => logged.add(failure): Unit)
    val options = NativeIoSyncServerOptions.customiseInterceptors.serverLog(log).options
    withEndpoints(endpoints, options) { server =>
      assertEquals(send(server, Method.GET, "/fail").status, StatusCode.InternalServerError)
    }
    assertEquals(logged.asScala.toList.map(_.getMessage), List("failed"))
  }

  test("reports complete response bodies to metrics, also a refused WebSocket handshake") {
    val webSocket = endpoint.get
      .in("ws")
      .out(webSocketBody[String, CodecFormat.TextPlain, String, CodecFormat.TextPlain](OxStreams))
      .handleSuccess(_ => (requests => requests))
    val bodies    = new AtomicInteger()
    val metric    = Metric[Identity, AtomicInteger](
      bodies,
      onRequest = (_, counter, _) => {
        EndpointMetric[Identity](onResponseBody = Some((_, _) => counter.incrementAndGet(): Unit))
      }
    )
    val options   = NativeIoSyncServerOptions.customiseInterceptors
      .metricsInterceptor(new MetricsRequestInterceptor[Identity](List(metric), Nil))
      .options
    withEndpoints(webSocket :: endpoints, options) { server =>
      assertEquals(send(server, Method.POST, "/text", body = "a").body, "a")
      assertEquals(send(server, Method.POST, "/text", body = "b").body, "b")
      assertEquals(send(server, Method.GET, "/ws").status, StatusCode.BadRequest)
    }
    assertEquals(bodies.get, 3)
  }

  test("answers CORS preflight requests") {
    val options =
      NativeIoSyncServerOptions.customiseInterceptors.corsInterceptor(CORSInterceptor.default[Identity]).options
    withEndpoints(endpoints, options) { server =>
      val preflight = Seq(Header("Origin", "http://example.com"), Header("Access-Control-Request-Method", "POST"))
      val reply     = send(server, Method.OPTIONS, target = "/text", headers = preflight)
      assert(reply.status.isSuccess, reply)
      assertEquals(reply.header("Access-Control-Allow-Origin"), Some("*"))
    }
  }

  test("answers a request whose URI is invalid with 400") {
    withEndpoints(endpoints) { server =>
      val invalidPort = Seq(Header("Host", "x:port"))
      assertEquals(send(server, Method.GET, target = "/count?n=1", headers = invalidPort).status, StatusCode.BadRequest)
    }
  }

  test("routes on the request target only, whatever the Host header holds") {
    withEndpoints(endpoints) { server =>
      val injected = Seq(Header("Host", "x/count?n=1&a="))
      assertEquals(send(server, Method.GET, target = "/other", headers = injected).status, StatusCode.BadRequest)
      val empty    = Seq(Header("Host", ""))
      assertEquals(send(server, Method.GET, target = "/count?n=1", headers = empty).body, "2")
    }
  }
}
