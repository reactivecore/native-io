package net.reactivecore.nativeio.http

import java.nio.file.Files
import scala.util.Using

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.{Fork, OpenSslServer, Tls, TlsClientOptions, TlsVerification}
import net.reactivecore.nativeio.TestConnections._

class HttpOverNetworkSpec extends munit.FunSuite {
  private val post = RequestHead(Method.POST, "/", Seq(Header("Host", "localhost")))

  test("echoes bodies over TCP, several on one connection") {
    val payload = Array.tabulate[Byte](1024 * 1024)(i => (i * 31 >> 8).toByte)
    withListener() { listener =>
      val server = new Fork(Using.resource(listener.accept()) { connection =>
        val http = new HttpServerConnection(connection)
        Iterator.continually(http.readRequest()).takeWhile(_.isDefined).flatten.foreach { request =>
          val writer = http.startResponse(ResponseHead(StatusCode.Ok))
          writeAll(writer, readAll(request.body))
          writer.finish()
        }
      })
      val client = new Fork(Using.resource(connect(listener)) { connection =>
        val http = new HttpClientConnection(connection)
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
