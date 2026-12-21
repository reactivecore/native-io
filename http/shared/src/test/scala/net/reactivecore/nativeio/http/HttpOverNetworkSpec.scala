package net.reactivecore.nativeio.http

import java.net.SocketTimeoutException
import java.nio.file.Files
import scala.concurrent.duration._
import scala.util.Using

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.{Fork, OpenSslServer, Tls, TlsClientOptions, TlsVerification}
import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.TestConnections._

class HttpOverNetworkSpec extends munit.FunSuite {
  private val post = RequestHead(Method.POST, "/", Seq(Header("Host", "localhost")))

  test("echoes bodies over TCP, several on one connection") {
    val payload = Array.tabulate[Byte](1024 * 1024)(i => (i * 31 >> 8).toByte)
    withListener() { listener =>
      val server = new Fork(Using.resource(new HttpServerConnection(listener.accept())) { http =>
        Iterator.continually(http.readRequest()).takeWhile(_.isDefined).flatten.foreach { request =>
          val writer = http.startResponse(ResponseHead(StatusCode.Ok))
          writeAll(writer, readAll(request.body))
          writer.finish()
        }
      })
      val client = new Fork(Using.resource(new HttpClientConnection(connect(listener))) { http =>
        (1 to 3).foreach { _ =>
          val writer = http.startRequest(post)
          payload.grouped(100000).foreach(writeAll(writer, _))
          writer.finish()
          assert(readAll(http.readResponse().body).sameElements(payload))
        }
      })
      client.join().toTry.get
      server.join().toTry.get
    }
  }

  test("reads a response that arrives while the body is still sent") {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        val http   = new HttpClientConnection(client)
        val server = use(listener.accept())
        val writer = http.startRequest(post.copy(headers = post.headers :+ Header.contentLength(1L << 40)))
        writer.flush()
        new HttpServerConnection(server).readRequest()
        writeAll(server, "HTTP/1.1 413 Content Too Large\r\nContent-Length: 0\r\n\r\n".getBytes)
        client.writeDeadline = Some(Deadline.now + 1.second)
        val chunk  = new Array[Byte](64 * 1024)
        intercept[SocketTimeoutException] {
          while (true) {
            writeAll(writer, chunk)
          }
        }
        assertEquals(http.readResponse().head.status, StatusCode.PayloadTooLarge)
        assert(!http.isReusable)
      }.get
    }
  }

  test("a connection the server has closed is not reusable") {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        val http   = new HttpClientConnection(client)
        val server = new HttpServerConnection(use(listener.accept()))
        http.writeRequest(RequestHead(Method.GET, "/", Seq(Header("Host", "localhost"))))
        server.readRequest()
        server.startResponse(ResponseHead(StatusCode.NoContent)).finish()
        http.readResponse()
        assert(http.isReusable)
        server.close()
        eventually(assert(client.isReadable))
        assert(!http.isReusable)
      }.get
    }
  }

  test("sends a request and reads the response over TLS") {
    val directory   = Files.createTempDirectory("http-spec")
    val certificate = OpenSslServer.createCertificate(directory, "DNS:localhost")
    val arguments   = Seq("-quiet", "-cert", certificate.certificate.toString, "-key", certificate.key.toString)
    Using.resource(new OpenSslServer(directory, arguments*)) { server =>
      val options = TlsClientOptions(TlsVerification.TrustedCertificates(certificate.pem))
      Using.resource(Tls.client(server.connect(), "localhost", options)) { connection =>
        val http = new HttpClientConnection(connection)
        http.writeRequest(post, "hello".getBytes)
        server.awaitText("Content-Length: 5\r\n\r\nhello")
        server.send("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nworld".getBytes)
        assertEquals(new String(readAll(http.readResponse().body)), "world")
        assert(http.isReusable)
      }
    }
  }
}
