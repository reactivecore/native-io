package net.reactivecore.nativeio.tapir

import java.util.concurrent.CountDownLatch
import scala.util.Using

import ox.Chunk
import ox.flow.Flow
import sttp.model.{Header, Method, StatusCode}
import sttp.model.sse.ServerSentEvent
import sttp.tapir._
import sttp.tapir.server.model.EndpointExtensions._

import net.reactivecore.nativeio.TestConnections.{readAll, readExactly}
import net.reactivecore.nativeio.http.{HttpClientConnection, RequestHead}
import net.reactivecore.nativeio.http.server.TestServers.{awaitOpen, connect}
import net.reactivecore.nativeio.tapir.TapirTestServers._

class TapirStreamingSpec extends munit.FunSuite {
  private val bytes = streamBinaryBody(OxStreams)(CodecFormat.OctetStream())

  /** Size of the bodies sent through the server, several times the size of a chunk. */
  private val LargeBody: Int = 100000

  private val endpoints = List(
    endpoint.post.in("echo").in(bytes).out(bytes).handleSuccess(identity),
    endpoint.post
      .in("count")
      .maxRequestBodyLength(4)
      .in(bytes)
      .out(stringBody)
      .handleSuccess(flow => flow.runFold(0)((total, chunk) => total + chunk.size).toString),
    endpoint.get.in("generated").out(bytes).handleSuccess(_ => generated(LargeBody)),
    endpoint.post
      .in("events")
      .in(serverSentEventsBody)
      .out(stringBody)
      .handleSuccess(events => events.runToList().flatMap(_.data).mkString(","))
  )

  test("streams request and response bodies in chunks") {
    withEndpoints(endpoints) { server =>
      val body = "x" * LargeBody
      val echo = send(server, Method.POST, target = "/echo", body = body)
      assertEquals((echo.body, echo.header("Transfer-Encoding")), (body, Some("chunked")))
      assertEquals(send(server, Method.GET, "/generated").body.length, LargeBody)
    }
  }

  test("refuses a streamed body above the limit of its endpoint with 413") {
    withEndpoints(endpoints) { server =>
      assertEquals(send(server, Method.POST, target = "/count", body = "1234").body, "4")
      assertEquals(send(server, Method.POST, target = "/count", body = "12345").status, StatusCode.PayloadTooLarge)
    }
  }

  test("parses server-sent events of a request") {
    withEndpoints(endpoints) { server =>
      val events = "data: a\n\nevent: e\ndata: b\n\n"
      assertEquals(send(server, Method.POST, target = "/events", body = events).body, "a,b")
    }
  }

  test("sends each server-sent event as it is emitted") {
    val release = new CountDownLatch(1)
    val events  = endpoint.get.in("events").out(serverSentEventsBody).handleSuccess { _ =>
      Flow.usingEmit[ServerSentEvent] { emit =>
        emit(ServerSentEvent(data = Some("first")))
        awaitOpen(release)
        emit(ServerSentEvent(data = Some("second")))
      }
    }
    withEndpoints(List(events)) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        http.writeRequest(RequestHead(Method.GET, "/events", Seq(Header("Host", "localhost"))))
        val response = http.readResponse()
        assertEquals(response.head.header("Content-Type"), Some("text/event-stream; charset=UTF-8"))
        val first    = "data: first\n\n"
        assertEquals(new String(readExactly(response.body, first.length), "UTF-8"), first)
        release.countDown()
        assertEquals(new String(readAll(response.body), "UTF-8"), "data: second\n\n")
      }
    }
  }

  /** Returns a flow of `size` bytes, made of chunks of one kilobyte. */
  private def generated(size: Int): Flow[Chunk[Byte]] = {
    val block = Array.fill[Byte](1000)('y'.toByte)
    Flow.usingEmit[Chunk[Byte]] { emit =>
      (0 until size / block.length).foreach(_ => emit(Chunk.fromArray(block)))
    }
  }
}
