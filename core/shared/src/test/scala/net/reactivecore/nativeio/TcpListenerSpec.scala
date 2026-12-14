package net.reactivecore.nativeio

import java.net.{BindException, Inet4Address, Inet6Address, Socket, UnknownHostException}
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.locks.ReentrantLock
import scala.util.Using

import net.reactivecore.nativeio.TestConnections._

class TcpListenerSpec extends munit.FunSuite {

  test("echoes until the client half-closes") {
    withListener() { listener =>
      val server = new Fork(Using.resource(listener.accept()) { connection =>
        writeAll(connection, readAll(connection))
      })
      Using.resource(connect(listener)) { client =>
        writeAll(client, "hello".getBytes)
        client.shutdownOutput()
        assertEquals(new String(readAll(client)), "hello")
      }
      server.join().toTry.get
    }
  }

  test("writes more than the socket buffers hold") {
    val payload = Array.tabulate[Byte](8 * 1024 * 1024)(_.toByte)
    val options = ListenOptions(connection = ConnectionOptions(sendBufferSize = Some(4096)))
    withListener(options = options) { listener =>
      val server   = new Fork(Using.resource(listener.accept())(writeAll(_, payload)))
      val received = Using.resource(connect(listener))(readAll)
      server.join().toTry.get
      assert(received.sameElements(payload))
    }
  }

  test("serves many connections at once") {
    val count = ListenOptions.DefaultBacklog - 1
    withListener() { listener =>
      new Fork({
        while (true) {
          val connection = listener.accept()
          new Fork(Using.resource(connection)(connection => writeAll(connection, Array(readByte(connection)))))
        }
      })
      Using.Manager { use =>
        val clients = (0 until count).map(_ => use(connect(listener)))
        clients.zipWithIndex.foreach { case (client, i) => writeAll(client, Array(i.toByte)) }
        clients.zipWithIndex.foreach { case (client, i) => assertEquals(readByte(client), i.toByte) }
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
      val reset = new Socket("127.0.0.1", listener.localAddress.getPort)
      reset.setSoLinger(true, 0)
      reset.close()
      Using.resource(connect(listener)) { client =>
        val clientPort           = client.localAddress.getPort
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
      writeAll(client, Array('x'.toByte))
      assertEquals(new Fork(readByte(connection)).join(), Right('x'.toByte))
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
    closeRepeatedly(_.close())
  }

  test("close frees the port on an interrupted thread, which stays interrupted") {
    closeRepeatedly { listener =>
      val closing = new Fork({
        Thread.currentThread().interrupt()
        listener.close()
        Thread.interrupted()
      })
      assertEquals(closing.join(), Right(true))
    }
  }

  test("each of several concurrent closes returns once the port is free") {
    val binding = new ReentrantLock()
    closeRepeatedly { listener =>
      val closers = Seq.fill(2)(new Fork({
        listener.close()
        binding.lock()
        try {
          TcpListener.bind("127.0.0.1", listener.localAddress.getPort).close()
        } finally {
          binding.unlock()
        }
      }))
      closers.foreach(_.join().toTry.get)
    }
  }

  test("a dual-stack listener accepts IPv4 and IPv6 clients with their address family") {
    withListener(host = "::") { listener =>
      Using.Manager { use =>
        use(connect(listener, "127.0.0.1"))
        assert(use(listener.accept()).remoteAddress.getAddress.isInstanceOf[Inet4Address])
        use(connect(listener, "::1"))
        assert(use(listener.accept()).remoteAddress.getAddress.isInstanceOf[Inet6Address])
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

  /** Closes listeners with a blocked `accept` through `close`, binding the port of each again right afterwards. */
  private def closeRepeatedly(close: TcpListener => Unit): Unit = {
    (0 until 20).foreach { _ =>
      val listener = TcpListener.bind("127.0.0.1", 0)
      val blocked  = new Fork(listener.accept())
      blocked.awaitParked()
      close(listener)
      TcpListener.bind("127.0.0.1", listener.localAddress.getPort).close()
      assert(blocked.join().left.exists(_.isInstanceOf[AsynchronousCloseException]))
    }
  }

  /** Runs `body` with a connected client and its accepted connection. */
  private def withAccepted[A](body: (TcpConnection, TcpConnection) => A): A = {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        body(client, use(listener.accept()))
      }.get
    }
  }
}
