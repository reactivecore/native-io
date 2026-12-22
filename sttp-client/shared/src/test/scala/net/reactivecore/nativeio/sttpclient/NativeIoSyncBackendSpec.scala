package net.reactivecore.nativeio.sttpclient

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import scala.concurrent.duration._
import scala.util.Using

import sttp.client4._
import sttp.model.{Header, HeaderNames, StatusCode, Uri}

import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.client.{ClientRequest, HttpClient}
import net.reactivecore.nativeio.http.server.{HttpHandler, TestServers}
import net.reactivecore.nativeio.http.server.TestServers._

class NativeIoSyncBackendSpec extends munit.FunSuite {

  /** Runs `body` with a backend and the URI of a server with `handler`. */
  private def withBackend(handler: HttpHandler)(body: (SyncBackend, Uri) => Unit): Unit = {
    withServer(TestServers.options())(handler) { server =>
      Using.resource(NativeIoSyncBackend()) { backend =>
        body(backend, uri"http://127.0.0.1:${server.localAddress.getPort}")
      }
    }
  }

  /** Answers with the request: method, target, content type and body. */
  private val describe: HttpHandler = (_, request, response) => {
    val head = request.head
    val text = s"${head.method} ${head.target} ${head.contentType.getOrElse("-")} ${new String(readAll(request.body))}"
    response.write(ResponseHead(StatusCode.Ok), text.getBytes)
  }

  test("GET") {
    withBackend(describe) { (backend, server) =>
      val response = basicRequest.get(server.addPath("a").addParam("b", "c")).send(backend)
      assertEquals(response.code, StatusCode.Ok)
      assertEquals(response.body, Right("GET /a?b=c - "))
    }
  }

  test("POST with each kind of body") {
    val file = Files.write(Files.createTempFile("sttp", ".txt"), "file".getBytes)
    withBackend(describe) { (backend, server) =>
      def post(request: PartialRequest[Either[String, String]]): String = {
        request.response(asStringAlways).post(server).send(backend).body
      }
      val binary                                                        = "POST / application/octet-stream"
      assertEquals(post(basicRequest.body("text")), "POST / text/plain; charset=utf-8 text")
      assertEquals(post(basicRequest.body(Map("a" -> "b"))), "POST / application/x-www-form-urlencoded a=b")
      assertEquals(post(basicRequest.body("array".getBytes)), s"$binary array")
      assertEquals(post(basicRequest.body(ByteBuffer.wrap("buffer".getBytes))), s"$binary buffer")
      assertEquals(post(basicRequest.body(new ByteArrayInputStream("stream".getBytes))), s"$binary stream")
      assertEquals(post(basicRequest.body(file)), s"$binary file")
    }
  }

  test("multipart") {
    withBackend(describe) { (backend, server) =>
      val parts = Seq(multipart("a", "1"), multipart("b", "2".getBytes).fileName("b.txt"))
      val text  = basicRequest.multipartBody(parts).response(asStringAlways).post(server).send(backend).body
      assert(text.startsWith("POST / multipart/form-data; boundary="), text)
      assert(text.contains("Content-Disposition: form-data; name=\"a\"\r\nContent-Type: text/plain"), text)
      assert(text.contains("name=\"b\"; filename=\"b.txt\"\r\n"), text)
      assert(text.contains("\r\n\r\n2\r\n--"), text)
    }
  }

  test("follows redirects as the request says") {
    val handler: HttpHandler = (connection, request, response) => {
      request.head.target match {
        case "/old"  => response.write(ResponseHead(StatusCode.Found, Seq(Header(HeaderNames.Location, "/new"))))
        case "/loop" => response.write(ResponseHead(StatusCode.Found, Seq(Header(HeaderNames.Location, "/loop"))))
        case _       => describe.handle(connection, request, response)
      }
    }
    withBackend(handler) { (backend, server) =>
      val request = basicRequest.get(server.addPath("old"))
      assertEquals(request.send(backend).body, Right("GET /new - "))
      assertEquals(request.followRedirects(false).send(backend).code, StatusCode.Found)
      val post    = basicRequest.body("x").post(server.addPath("old")).response(asStringAlways)
      assertEquals(post.send(backend).body, "POST /new text/plain; charset=utf-8 x")
      assertEquals(post.redirectToGet(true).send(backend).body, "GET /new - ")
      assertEquals(post.put(server.addPath("old")).redirectToGet(true).send(backend).body, "GET /new - ")
      val loop    = basicRequest.get(server.addPath("loop")).maxRedirects(3)
      assertEquals(intercept[SttpClientException.TooManyRedirectsException](loop.send(backend)).redirects, 3)
    }
  }

  test("sends a file body again after a redirect, but no input stream") {
    val file                 = Files.write(Files.createTempFile("sttp", ".txt"), "file".getBytes)
    val handler: HttpHandler = (connection, request, response) => {
      if (request.head.target == "/old") {
        readAll(request.body)
        response.write(ResponseHead(StatusCode.Found, Seq(Header(HeaderNames.Location, "/new"))))
      } else {
        describe.handle(connection, request, response)
      }
    }
    withBackend(handler) { (backend, server) =>
      val post = basicRequest.post(server.addPath("old")).response(asStringAlways)
      assertEquals(post.body(file).send(backend).body, "POST /new application/octet-stream file")
      assertEquals(post.body(new ByteArrayInputStream("stream".getBytes)).send(backend).code, StatusCode.Found)
    }
  }

  test("an error status is a response") {
    withBackend((_, _, response) => response.write(ResponseHead(StatusCode.NotFound), "gone".getBytes)) {
      (backend, server) =>
        val response = basicRequest.get(server).send(backend)
        assertEquals(response.code, StatusCode.NotFound)
        assertEquals(response.body, Left("gone"))
    }
  }

  test("a compressed response fails unless decompression is disabled") {
    val head = ResponseHead(StatusCode.Ok, Seq(Header(HeaderNames.ContentEncoding, "gzip")))
    withBackend((_, _, response) => response.write(head, "zipped".getBytes)) { (backend, server) =>
      val request = basicRequest.get(server)
      intercept[SttpClientException.ReadException](request.send(backend))
      assertEquals(request.disableAutoDecompression.send(backend).body, Right("zipped"))
    }
  }

  test("an empty Content-Encoding is no encoding") {
    val head = ResponseHead(StatusCode.Ok, Seq(Header(HeaderNames.ContentEncoding, "")))
    withBackend((_, _, response) => response.write(head, "plain".getBytes)) { (backend, server) =>
      assertEquals(basicRequest.get(server).send(backend).body, Right("plain"))
    }
  }

  test("readTimeout ends a request without an answer") {
    val answer = new CountDownLatch(1)
    withBackend((_, _, _) => awaitOpen(answer)) { (backend, server) =>
      intercept[SttpClientException.TimeoutException] {
        basicRequest.get(server).readTimeout(50.millis).send(backend)
      }
      answer.countDown()
    }
  }

  test("a failed connect throws ConnectException") {
    val port = withServer(TestServers.options())(echo)(_.localAddress.getPort)
    Using.resource(NativeIoSyncBackend()) { backend =>
      intercept[SttpClientException.ConnectException](basicRequest.get(uri"http://127.0.0.1:$port").send(backend))
    }
  }

  test("reads a response into a file, both types and up to a limit") {
    val file = Files.createTempFile("sttp", ".out")
    withBackend((_, _, response) => response.write(ResponseHead(StatusCode.Ok), "12345".getBytes)) {
      (backend, server) =>
        val request = basicRequest.get(server)
        request.response(asPathAlways(file)).send(backend)
        assertEquals(Files.readString(file), "12345")
        val both    = request.response(asBoth(asStringAlways, asByteArrayAlways)).send(backend).body
        assertEquals((both._1, new String(both._2)), ("12345", "12345"))
        assertEquals(request.maxResponseBodyLength(5).send(backend).body, Right("12345"))
        intercept[SttpClientException.ReadException](request.maxResponseBodyLength(4).send(backend))
    }
  }

  test("a given client stays open") {
    withServer(TestServers.options())(describe) { server =>
      Using.resource(new HttpClient()) { client =>
        val uri = uri"http://127.0.0.1:${server.localAddress.getPort}"
        NativeIoSyncBackend.usingClient(client).close()
        assertEquals(client.send(ClientRequest(sttp.model.Method.GET, uri))(_.head.status), StatusCode.Ok)
      }
    }
  }
}
