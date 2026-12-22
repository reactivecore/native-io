package net.reactivecore.nativeio.http.client

import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch}
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._
import scala.util.Using

import sttp.model.{Header, Method, StatusCode, Uri}
import sttp.model.Uri.UriContext

import net.reactivecore.nativeio.{ConnectOptions, Fork, OpenSslServer, TlsClientOptions, TlsVerification}
import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.TestConnections.{readAll, withListener, writeAll}
import net.reactivecore.nativeio.http.{HttpServerConnection, ResponseHead}
import net.reactivecore.nativeio.http.server.{HttpHandler, TestServers}
import net.reactivecore.nativeio.http.server.TestServers._

class HttpClientSpec extends munit.FunSuite {

  /** Runs `body` with a client and the URI of a server with `handler`. */
  private def withClient(options: HttpClientOptions = HttpClientOptions())(handler: HttpHandler)(
      body: (HttpClient, Uri) => Unit
  ): Unit = {
    withServer(TestServers.options())(handler) { server =>
      Using.resource(new HttpClient(options)) { client =>
        body(client, uri"http://127.0.0.1:${server.localAddress.getPort}")
      }
    }
  }

  /** Sends `request` and returns the body of the response. */
  private def fetch(client: HttpClient, request: ClientRequest): String = {
    client.send(request)(response => new String(readAll(response.body)))
  }

  /** Answers with the port of the client, which tells its connections apart. */
  private val clientPort: HttpHandler = (connection, _, response) => {
    response.write(ResponseHead(StatusCode.Ok), connection.remote.getPort.toString.getBytes)
  }

  test("sends target, headers and body") {
    val handler: HttpHandler = (_, request, response) => {
      val head = request.head
      val text = s"${head.method} ${head.target} ${head.header("X-Test")} ${new String(readAll(request.body))}"
      response.write(ResponseHead(StatusCode.Ok), text.getBytes)
    }
    withClient()(handler) { (client, server) =>
      val headers = Seq(Header("X-Test", "1"))
      val bytes   = RequestBody.Bytes("bytes".getBytes)
      val chunked = RequestBody.Stream(None, writeAll(_, "chunked".getBytes))
      val sized   = RequestBody.Stream(Some(5), writeAll(_, "sized".getBytes))
      val target  = server.addPath("a b").addParam("q", "ü")
      assertEquals(
        fetch(client, ClientRequest(Method.POST, target, headers, bytes)),
        "POST /a%20b?q=%C3%BC Some(1) bytes"
      )
      assertEquals(fetch(client, ClientRequest(Method.POST, server, body = chunked)), "POST / None chunked")
      assertEquals(fetch(client, ClientRequest(Method.POST, server, body = sized)), "POST / None sized")
    }
  }

  test("requests in turn use one connection, a response that is not read to the end closes it") {
    withClient()(clientPort) { (client, server) =>
      val request = ClientRequest(Method.GET, server)
      val first   = fetch(client, request)
      assertEquals(fetch(client, request), first)
      client.send(request)(_ => ())
      assertNotEquals(fetch(client, request), first)
    }
  }

  test("an expired connection is not used again") {
    withClient(HttpClientOptions(idleTimeout = 1.milli))(clientPort) { (client, server) =>
      val first = fetch(client, ClientRequest(Method.GET, server))
      Thread.sleep(20)
      assertNotEquals(fetch(client, ClientRequest(Method.GET, server)), first)
    }
  }

  test("parallel requests use separate connections up to the limit of the host, the next one waits") {
    val arrived              = new ConcurrentLinkedQueue[String]()
    val answer               = new CountDownLatch(1)
    val handler: HttpHandler = (connection, request, response) => {
      arrived.add(request.head.target)
      awaitOpen(answer)
      clientPort.handle(connection, request, response)
    }
    withClient(HttpClientOptions(maxConnectionsPerHost = 2, requestTimeout = None))(handler) { (client, server) =>
      def start(path: String): Fork[String] = new Fork(fetch(client, ClientRequest(Method.GET, server.addPath(path))))
      val parallel                          = Seq(start("1"), start("2"))
      eventually(assertEquals(arrived.size, 2))
      val waiting                           = start("3")
      waiting.awaitParked()
      assertEquals(arrived.asScala.toSet, Set("/1", "/2"))
      answer.countDown()
      val ports                             = parallel.map(_.join())
      assertEquals(ports.distinct.size, 2)
      assert(ports.contains(waiting.join()))
    }
  }

  test("a request that gets no connection within its timeout fails") {
    val arrived              = new CountDownLatch(1)
    val answer               = new CountDownLatch(1)
    val handler: HttpHandler = (connection, request, response) => {
      arrived.countDown()
      awaitOpen(answer)
      clientPort.handle(connection, request, response)
    }
    withClient(HttpClientOptions(maxConnections = 1))(handler) { (client, server) =>
      val running = new Fork(fetch(client, ClientRequest(Method.GET, server)))
      awaitOpen(arrived)
      intercept[SocketTimeoutException] {
        client.send(ClientRequest(Method.GET, server), Some(50.millis), RedirectRules(max = 0, toGet = Set.empty))(
          (_, _) => ()
        )
      }
      answer.countDown()
      assert(running.join().isRight)
    }
  }

  /** Answers the next request on `http`. */
  private def answer(http: HttpServerConnection, status: StatusCode): Unit = {
    http.readRequest()
    http.writeResponse(ResponseHead(status))
  }

  test("a connection that the server closed is not used again") {
    withListener() { listener =>
      val closed = new CountDownLatch(1)
      val server = new Fork({
        Using.resource(new HttpServerConnection(listener.accept()))(answer(_, StatusCode.Ok))
        closed.countDown()
        Using.resource(new HttpServerConnection(listener.accept()))(answer(_, StatusCode.Accepted))
      })
      Using.resource(new HttpClient()) { client =>
        val request = ClientRequest(Method.POST, uri"http://127.0.0.1:${listener.localAddress.getPort}")
        assertEquals(client.send(request)(_.head.status), StatusCode.Ok)
        awaitOpen(closed)
        assertEquals(client.send(request)(_.head.status), StatusCode.Accepted)
      }
      assert(server.join().isRight)
    }
  }

  test("sends an idempotent request again when a used connection ends without a response") {
    withListener() { listener =>
      val server = new Fork({
        Using.resource(new HttpServerConnection(listener.accept())) { http =>
          answer(http, StatusCode.Ok)
          http.readRequest()
        }
        Using.resource(new HttpServerConnection(listener.accept()))(answer(_, StatusCode.Accepted))
      })
      Using.resource(new HttpClient()) { client =>
        val request = ClientRequest(Method.GET, uri"http://127.0.0.1:${listener.localAddress.getPort}")
        assertEquals(client.send(request)(_.head.status), StatusCode.Ok)
        assertEquals(client.send(request)(_.head.status), StatusCode.Accepted)
      }
      assert(server.join().isRight)
    }
  }

  test("closing the client ends running requests and refuses further ones") {
    val arrived              = new CountDownLatch(1)
    val handler: HttpHandler = (_, _, _) => {
      arrived.countDown()
      Thread.sleep(Fork.TimeoutMillis)
    }
    withClient()(handler) { (client, server) =>
      val running = new Fork(fetch(client, ClientRequest(Method.POST, server)))
      awaitOpen(arrived)
      client.close()
      assert(running.join().left.exists(_.isInstanceOf[IOException]), running.join())
      intercept[IllegalStateException](fetch(client, ClientRequest(Method.GET, server)))
    }
  }

  test("connects with TLS for https") {
    val directory   = Files.createTempDirectory("http-client-spec")
    val certificate = OpenSslServer.createCertificate(directory, "DNS:localhost")
    val arguments   = Seq("-quiet", "-cert", certificate.certificate.toString, "-key", certificate.key.toString)
    Using.resource(new OpenSslServer(directory, arguments*)) { server =>
      val port    = Using.resource(server.connect())(_.remoteAddress.getPort)
      val options = HttpClientOptions(tls = TlsClientOptions(TlsVerification.TrustedCertificates(certificate.pem)))
      Using.resource(new HttpClient(options)) { client =>
        val result = new Fork(client.send(ClientRequest(Method.GET, uri"https://localhost:$port")) { response =>
          val text = new String(readAll(response.body))
          Thread.currentThread().interrupt() // Must not lose the result
          text
        })
        server.awaitText(s"Host: localhost:$port\r\n\r\n")
        server.send("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nworld".getBytes)
        assertEquals(result.join(), Right("world"))
      }
    }
  }

  test("the connect timeout covers the TLS handshake") {
    withListener() { listener =>
      val options = HttpClientOptions(requestTimeout = None, connect = ConnectOptions(timeout = Some(50.millis)))
      Using.resource(new HttpClient(options)) { client =>
        val request = ClientRequest(Method.GET, uri"https://127.0.0.1:${listener.localAddress.getPort}")
        val result  = new Fork(fetch(client, request)).join()
        assert(result.left.exists(_.isInstanceOf[SocketTimeoutException]), result)
      }
    }
  }

  test("a request does not print credentials") {
    val request = ClientRequest(Method.GET, uri"http://user:secret@host/a", Seq(Header("Authorization", "secret")))
    assertEquals(request.toString, "GET http://host/a [Authorization: ***]")
  }

  test("rejects other URIs") {
    Using.resource(new HttpClient()) { client =>
      Seq(uri"ftp://localhost", uri"/path").foreach { uri =>
        intercept[IllegalArgumentException](fetch(client, ClientRequest(Method.GET, uri)))
      }
    }
  }
}
