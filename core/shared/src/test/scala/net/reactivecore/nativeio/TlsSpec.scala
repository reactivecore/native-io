package net.reactivecore.nativeio

import java.net.SocketTimeoutException
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.nio.file.{Files, Path}
import scala.concurrent.duration._
import scala.util.Using

import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.TestConnections._

class TlsSpec extends munit.FunSuite {
  private lazy val directory: Path              = Files.createTempDirectory("tls-spec")
  private lazy val certificate: TestCertificate =
    OpenSslServer.createCertificate(directory, "DNS:localhost", "IP:127.0.0.1")

  test("sends a request and reads the response on one thread") {
    withClient("-quiet") { (server, client) =>
      writeAll(client, "request".getBytes)
      server.awaitOutput(_.sameElements("request".getBytes))
      server.send("response".getBytes)
      assertEquals(new String(readExactly(client, 8)), "response")
    }
  }

  test("transfers large data in both directions at once") {
    val payload = Array.tabulate[Byte](4 * 1024 * 1024)(i => (i * 31 >> 8).toByte)
    withClient("-quiet") { (server, client) =>
      val sender   = new Fork(server.send(payload))
      val writer   = new Fork(writeAll(client, payload))
      val received = new Fork(readExactly(client, payload.length)).join().toTry.get
      writer.join().toTry.get
      sender.join().toTry.get
      assert(received.sameElements(payload))
      server.awaitOutput(_.sameElements(payload))
    }
  }

  test("rejects a certificate the system does not trust") {
    withServer() { server =>
      val connection = server.connect()
      intercept[TlsException](Tls.client(connection, "localhost"))
      intercept[ClosedChannelException](readByte(connection))
    }
  }

  test("rejects a trusted certificate of another host") {
    withServer() { server =>
      intercept[TlsException](Tls.client(server.connect(), "example.org", trusting(certificate)))
    }
  }

  test("accepts a trusted certificate for an IP address") {
    withServer() { server =>
      Tls.client(server.connect(), "127.0.0.1", trusting(certificate)).close()
    }
  }

  test("accepts every certificate when told to") {
    withServer() { server =>
      val options = TlsClientOptions(TlsVerification.InsecureAcceptAll)
      Tls.client(server.connect(), "example.org", options).close()
    }
  }

  test("rejects trusted certificates that are not PEM") {
    withServer() { server =>
      val options = TlsClientOptions(TlsVerification.TrustedCertificates("no certificate"))
      intercept[TlsException](Tls.client(server.connect(), "localhost", options))
    }
  }

  test("sends the server name, so that the server can choose its certificate") {
    val other = OpenSslServer.createCertificate(directory, "DNS:other.test")
    val names = Seq("-servername", "other.test", "-cert2", other.certificate.toString, "-key2", other.key.toString)
    withServer(names*) { server =>
      Tls.client(server.connect(), "other.test", trusting(other)).close()
    }
  }

  test("accepts a trusted certificate that another authority signed") {
    val signed = OpenSslServer.createSignedCertificate(directory, "DNS:signed.test", certificate)
    Using.resource(new OpenSslServer(directory, "-cert", signed.certificate.toString, "-key", signed.key.toString)) {
      server =>
        Tls.client(server.connect(), "signed.test", trusting(signed)).close()
    }
  }

  test("accepts a host name with a last dot") {
    withServer() { server =>
      Tls.client(server.connect(), "localhost.", trusting(certificate)).close()
    }
  }

  test("an invalid host name throws TlsException") {
    withServer() { server =>
      intercept[TlsException](Tls.client(server.connect(), "a..b", trusting(certificate)))
    }
  }

  test("a server name without characters is refused") {
    withServer() { server =>
      intercept[IllegalArgumentException](Tls.client(server.connect(), ".", trusting(certificate)))
    }
  }

  test("a peer that ends the connection during the handshake throws IOException") {
    withListener() { listener =>
      val server = new Fork(listener.accept().close())
      intercept[java.io.IOException](Tls.client(connect(listener), "localhost"))
      server.join().toTry.get
    }
  }

  test("a goodbye of the peer ends the stream") {
    assumeOpenSsl()
    withClient("-www") { (_, client) =>
      writeAll(client, "GET / HTTP/1.0\r\n\r\n".getBytes)
      assert(new String(readAll(client)).startsWith("HTTP/1.0 200"))
      client.shutdownOutput()
      assertEquals(readAll(client).length, 0)
    }
  }

  test("is readable while plain text waits or once the peer is gone, not while idle") {
    withClient("-quiet") { (server, client) =>
      assert(!client.isReadable)
      server.send("x".getBytes)
      eventually(assert(client.isReadable))
      assertEquals(new String(readExactly(client, 1)), "x")
      assert(!client.isReadable)
      server.close()
      eventually(assert(client.isReadable))
    }
  }

  test("a connection cut off without a goodbye throws TlsException") {
    withClient("-quiet") { (server, client) =>
      server.send("partial".getBytes)
      assertEquals(new String(readExactly(client, 7)), "partial")
      server.close()
      intercept[TlsException](readByte(client))
    }
  }

  test("shutdownOutput says goodbye, later writes fail") {
    assumeOpenSsl()
    withClient() { (server, client) =>
      client.shutdownOutput()
      server.awaitText("DONE")
      intercept[ClosedChannelException](writeAll(client, Array(1.toByte)))
    }
  }

  test("reading after shutdownOutput does not pretend that the stream ended on macOS Native") {
    assume(isMacOsNative, "Only Secure Transport cannot read after shutdownOutput")
    withClient("-quiet") { (_, client) =>
      client.shutdownOutput()
      intercept[TlsException](readAll(client))
    }
  }

  test("an interrupt ends a blocked read without consuming data") {
    withClient("-quiet") { (server, client) =>
      val blocked = new Fork(readByte(client))
      blocked.awaitParked()
      blocked.thread.interrupt()
      assert(blocked.join().left.exists(_.isInstanceOf[InterruptedException]))
      server.send("x".getBytes)
      assertEquals(readByte(client), 'x'.toByte)
    }
  }

  test("a read that times out consumes nothing and leaves the connection usable") {
    withClient("-quiet") { (server, client) =>
      client.readDeadline = Some(ShortMillis.millis.fromNow)
      assert(new Fork(readByte(client)).join().left.exists(_.isInstanceOf[SocketTimeoutException]))
      client.readDeadline = None
      server.send("ab".getBytes)
      assertEquals(readByte(client), 'a'.toByte)
      client.readDeadline = Some(Deadline.now)
      intercept[SocketTimeoutException](readByte(client))
      client.readDeadline = None
      assertEquals(readByte(client), 'b'.toByte)
      writeAll(client, "answer".getBytes)
      server.awaitText("answer")
    }
  }

  test("a passed deadline ends writes before they send anything") {
    withClient("-quiet") { (server, client) =>
      client.writeDeadline = Some(Deadline.now)
      intercept[SocketTimeoutException](writeAll(client, "a".getBytes))
      writeAll(client, Array.emptyByteArray)
      client.writeDeadline = None
      writeAll(client, "b".getBytes)
      server.awaitOutput(_.sameElements("b".getBytes))
    }
  }

  test("a write that times out on the way makes later writes fail") {
    withServer("-quiet") { server =>
      val connection = new StallingConnection(server.connect())
      Using.resource(Tls.client(connection, "localhost", trusting(certificate))) { client =>
        connection.stalled = true
        intercept[SocketTimeoutException](writeAll(client, "a".getBytes))
        connection.stalled = false
        intercept[TlsException](writeAll(client, "b".getBytes))
      }
    }
  }

  test("has the deadlines of the connection below") {
    withServer() { server =>
      val connection = server.connect()
      Using.resource(Tls.client(connection, "localhost", trusting(certificate))) { client =>
        val (read, write) = (Some(1.hour.fromNow), Some(2.hours.fromNow))
        client.readDeadline = read
        client.writeDeadline = write
        assertEquals((connection.readDeadline, connection.writeDeadline), (read, write))
        assertEquals((client.readDeadline, client.writeDeadline), (read, write))
      }
    }
  }

  test("a handshake without an answer times out") {
    withListener() { listener =>
      val connection = connect(listener)
      connection.readDeadline = Some(ShortMillis.millis.fromNow)
      intercept[SocketTimeoutException](Tls.client(connection, "localhost"))
      intercept[ClosedChannelException](readByte(connection))
    }
  }

  test("close wakes a blocked read, later reads fail") {
    withClient("-quiet") { (_, client) =>
      val blocked = new Fork(readByte(client))
      blocked.awaitParked()
      client.close()
      assert(blocked.join().left.exists(_.isInstanceOf[AsynchronousCloseException]))
      intercept[ClosedChannelException](readByte(client))
    }
  }

  test("answers a key update with the next write") {
    assumeOpenSsl()
    assume(!isMacOsNative, "macOS Native has no TLS 1.3")
    withClient() { (server, client) =>
      server.send("K\n".getBytes)
      writeAll(client, "before\n".getBytes)
      server.awaitText("before\n")
      server.send("after\n".getBytes)
      assertEquals(new String(readExactly(client, 6)), "after\n")
      writeAll(client, "answer\n".getBytes)
      server.awaitText("answer\n")
    }
  }

  test("refuses a renegotiation") {
    withClient("-tls1_2") { (server, client) =>
      writeAll(client, "before\n".getBytes)
      server.awaitText("before\n")
      server.send("r\n".getBytes)
      val failure = new Fork(readByte(client)).join().left.toOption
      assert(failure.exists(e => e.isInstanceOf[TlsException] && e.getMessage.contains("renegotiation")), failure)
    }
  }

  private def assumeOpenSsl(): Unit = {
    assume(OpenSslServer.isOpenSsl, "The s_server of LibreSSL has no goodbye, close report or key update")
  }

  private def isMacOsNative: Boolean = {
    System.getProperty("java.vm.name") == "Scala Native" && System.getProperty("os.name").startsWith("Mac")
  }

  private def trusting(certificate: TestCertificate): TlsClientOptions = {
    TlsClientOptions(TlsVerification.TrustedCertificates(certificate.pem))
  }

  private def withServer[A](arguments: String*)(body: OpenSslServer => A): A = {
    val files = Seq("-cert", certificate.certificate.toString, "-key", certificate.key.toString)
    Using.resource(new OpenSslServer(directory, (files ++ arguments)*))(body)
  }

  /** Runs `body` with a server and a client that trusts it. */
  private def withClient[A](arguments: String*)(body: (OpenSslServer, Connection) => A): A = {
    withServer(arguments*) { server =>
      Using.resource(Tls.client(server.connect(), "localhost", trusting(certificate)))(body(server, _))
    }
  }
}

/** Lets the writes to `connection` time out while `stalled`. */
private final class StallingConnection(connection: Connection) extends Connection {
  export connection.{write as _, *}

  var stalled = false

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    if (stalled) {
      throw new SocketTimeoutException()
    }
    connection.write(buffer, offset, length)
  }
}
