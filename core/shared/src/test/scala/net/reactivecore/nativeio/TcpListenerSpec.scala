package net.reactivecore.nativeio

import java.io.ByteArrayOutputStream
import java.net.{BindException, Inet4Address, Inet6Address, Socket, UnknownHostException}
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import scala.util.{Try, Using}

class TcpListenerSpec extends munit.FunSuite {

  test("echoes until the client half-closes") {
    withListener() { listener =>
      val server = new Fork(Using.resource(listener.accept()) { connection =>
        val received = readAll(connection)
        connection.write(received, 0, received.length)
      })
      Using.resource(connect(listener)) { client =>
        client.getOutputStream.write("hello".getBytes)
        client.shutdownOutput()
        assertEquals(new String(client.getInputStream.readAllBytes()), "hello")
      }
      server.join().toTry.get
    }
  }

  test("writes more than the socket buffers hold") {
    val payload = Array.tabulate[Byte](8 * 1024 * 1024)(_.toByte)
    val options = ListenOptions(connection = ConnectionOptions(sendBufferSize = Some(4096)))
    withListener(options = options) { listener =>
      val server   = new Fork(Using.resource(listener.accept())(_.write(payload, 0, payload.length)))
      val received = Using.resource(connect(listener))(_.getInputStream.readAllBytes())
      server.join().toTry.get
      assert(received.sameElements(payload))
    }
  }

  test("serves many connections at once") {
    val count = 200
    withListener() { listener =>
      new Fork({
        while (true) {
          val connection = listener.accept()
          new Fork(Using.resource(connection) { connection =>
            val byte = new Array[Byte](1)
            connection.read(byte, 0, 1)
            connection.write(byte, 0, 1)
          })
        }
      })
      Using.Manager { use =>
        val clients = (0 until count).map(_ => use(connect(listener)))
        clients.zipWithIndex.foreach { case (client, i) => client.getOutputStream.write(i) }
        clients.zipWithIndex.foreach { case (client, i) => assertEquals(client.getInputStream.read(), i & 0xff) }
      }.get
    }
  }

  test("several threads accept from one listener") {
    withListener() { listener =>
      val acceptors = (0 until 2).map(_ => new Fork(listener.accept()))
      acceptors.foreach(_.awaitParked())
      Using.Manager { use =>
        (0 until 2).foreach(_ => use(connect(listener)))
        acceptors.foreach(acceptor => use(acceptor.join().toTry.get))
      }.get
    }
  }

  test("accepts the next client after one that reset its connection") {
    withListener() { listener =>
      val reset = connect(listener)
      reset.setSoLinger(true, 0)
      reset.close()
      Using.resource(connect(listener)) { client =>
        val clientPort           = client.getLocalPort
        def acceptClient(): Unit = Using.resource(listener.accept()) { connection =>
          if (connection.remoteAddress.getPort != clientPort) {
            acceptClient()
          }
        }
        new Fork(acceptClient()).join().toTry.get
      }
    }
  }

  test("an interrupt ends a blocked read without consuming data") {
    withAccepted { (client, connection) =>
      val buffer  = new Array[Byte](1)
      val blocked = new Fork(connection.read(buffer, 0, 1))
      blocked.awaitParked()
      blocked.thread.interrupt()
      assert(blocked.join().left.exists(_.isInstanceOf[InterruptedException]))
      client.getOutputStream.write('x')
      assertEquals(new Fork(connection.read(buffer, 0, 1)).join(), Right(1))
      assertEquals(buffer(0), 'x'.toByte)
    }
  }

  test("an interrupt ends a blocked accept") {
    withListener() { listener =>
      val blocked = new Fork(listener.accept())
      blocked.awaitParked()
      blocked.thread.interrupt()
      assert(blocked.join().left.exists(_.isInstanceOf[InterruptedException]))
    }
  }

  test("close wakes a blocked read, later reads fail") {
    withAccepted { (_, connection) =>
      val buffer  = new Array[Byte](1)
      val blocked = new Fork(connection.read(buffer, 0, 1))
      blocked.awaitParked()
      connection.close()
      assert(blocked.join().left.exists(_.isInstanceOf[AsynchronousCloseException]))
      intercept[ClosedChannelException](connection.read(buffer, 0, 1))
    }
  }

  test("close wakes a blocked accept and frees the port") {
    val listener = TcpListener.bind("127.0.0.1", 0)
    val blocked  = new Fork(listener.accept())
    blocked.awaitParked()
    listener.close()
    assert(blocked.join().left.exists(_.isInstanceOf[AsynchronousCloseException]))
    TcpListener.bind("127.0.0.1", listener.localAddress.getPort).close()
  }

  test("a dual-stack listener accepts IPv4 clients with an IPv4 address") {
    withListener(host = "::") { listener =>
      Using.Manager { use =>
        use(connect(listener, "127.0.0.1"))
        val accepted = use(new Fork(listener.accept()).join().toTry.get)
        assert(accepted.remoteAddress.getAddress.isInstanceOf[Inet4Address])
      }.get
    }
  }

  test("a dual-stack listener accepts IPv6 clients with an IPv6 address") {
    withListener(host = "::") { listener =>
      val client = Try(connect(listener, "::1"))
      assume(client.isSuccess, s"The java.net client cannot reach ::1 here: ${client.failed.toOption}")
      Using.Manager { use =>
        use(client.get)
        val accepted = use(new Fork(listener.accept()).join().toTry.get)
        assert(accepted.remoteAddress.getAddress.isInstanceOf[Inet6Address])
      }.get
    }
  }

  test("binding a port in use throws BindException") {
    withListener() { listener =>
      intercept[BindException](TcpListener.bind("127.0.0.1", listener.localAddress.getPort))
    }
  }

  test("binding an unknown host throws UnknownHostException") {
    intercept[UnknownHostException](TcpListener.bind("no-such-host.invalid", 0))
  }

  private def withListener[A](host: String = "127.0.0.1", options: ListenOptions = ListenOptions())(
      body: TcpListener => A
  ): A = {
    Using.resource(TcpListener.bind(host, 0, options))(body)
  }

  /** Runs `body` with a connected client and its accepted connection. */
  private def withAccepted[A](body: (Socket, TcpConnection) => A): A = {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        body(client, use(listener.accept()))
      }.get
    }
  }

  private def connect(listener: TcpListener, host: String = "127.0.0.1"): Socket = {
    new Socket(host, listener.localAddress.getPort)
  }

  private def readAll(reader: ByteReader): Array[Byte] = {
    val result = new ByteArrayOutputStream()
    val buffer = new Array[Byte](1024)
    var count  = reader.read(buffer, 0, buffer.length)
    while (count >= 0) {
      result.write(buffer, 0, count)
      count = reader.read(buffer, 0, buffer.length)
    }
    result.toByteArray
  }
}
