package net.reactivecore.nativeio

import java.io.IOException
import java.net.{ConnectException, InetAddress, UnknownHostException}
import scala.concurrent.duration._
import scala.util.Using

import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.TestConnections._

class TcpConnectionSpec extends munit.FunSuite {

  test("transfers large data in both directions at once") {
    val payload = Array.tabulate[Byte](4 * 1024 * 1024)(i => (i * 31 >> 8).toByte)
    (0 until 5).foreach { _ =>
      withListener() { listener =>
        Using.Manager { use =>
          val ends    = Seq(use(connect(listener)), use(listener.accept()))
          val writers = ends.map(end => new Fork(writeAll(end, payload)))
          val readers = ends.map(end => new Fork(readExactly(end, payload.length)))
          writers.foreach(_.join().toTry.get)
          readers.foreach(reader => assert(reader.join().toTry.get.sameElements(payload)))
        }.get
      }
    }
  }

  test("accepted and opened connections probe idle peers when told to") {
    Seq(true, false).foreach { keepAlive =>
      val options = TcpOptions(keepAlive = keepAlive)
      withListener(options = ListenOptions(connection = options)) { listener =>
        Using.Manager { use =>
          val port   = listener.localAddress.getPort
          val opened = use(TcpConnection.connect("127.0.0.1", port, ConnectOptions(connection = options)))
          assertEquals(SocketState.keepAlive(opened), keepAlive)
          assertEquals(SocketState.keepAlive(use(listener.accept())), keepAlive)
        }.get
      }
    }
  }

  test("is readable while bytes or the end of the stream wait, not while idle") {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        val server = use(listener.accept())
        assert(!client.isReadable)
        writeAll(server, Array[Byte](0))
        eventually(assert(client.isReadable))
        assertEquals(readByte(client), 0.toByte)
        assert(!client.isReadable)
        server.close()
        eventually(assert(client.isReadable))
        assertEquals(client.read(new Array[Byte](1), 0, 1), -1)
      }.get
    }
  }

  test("a read fails after `isReadable` found a connection reset") {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        SocketState.reset(use(listener.accept()))
        eventually(assert(client.isReadable))
        intercept[IOException](client.read(new Array[Byte](1), 0, 1))
      }.get
    }
  }

  test("a refused connection throws ConnectException") {
    val port = withListener()(_.localAddress.getPort)
    intercept[ConnectException](TcpConnection.connect("127.0.0.1", port))
  }

  test("an unknown host throws UnknownHostException") {
    intercept[UnknownHostException](TcpConnection.connect("no-such-host.invalid", 80))
  }

  test("tries the addresses of a host in order until one accepts") {
    withListener() { listener =>
      val addresses = List(InetAddress.getByName("::1"), InetAddress.getByName("127.0.0.1"))
      Using.resource(Connector.connectFirst(addresses, listener.localAddress.getPort, TcpOptions())) { connection =>
        assertEquals(connection.remoteAddress.getAddress, InetAddress.getByName("127.0.0.1"))
      }
    }
  }

  test("passes over an address that does not answer within its share of the timeout") {
    withListener() { listener =>
      val addresses = List(InetAddress.getByName(UnroutableHost), InetAddress.getByName("127.0.0.1"))
      val deadline  = Some(Deadline.now + 2.seconds)
      Using.resource(Connector.connectFirst(addresses, listener.localAddress.getPort, TcpOptions(), deadline)) {
        connection =>
          assertEquals(connection.remoteAddress.getAddress, InetAddress.getByName("127.0.0.1"))
      }
    }
  }

  test("throws the last failure with the earlier ones suppressed") {
    val port      = withListener()(_.localAddress.getPort)
    val addresses = List.fill(2)(InetAddress.getByName("127.0.0.1"))
    val failure   = intercept[ConnectException](Connector.connectFirst(addresses, port, TcpOptions()))
    assertEquals(failure.getSuppressed.length, 1)
  }

  test("an interrupt ends a blocked connect") {
    val blocked = new Fork(TcpConnection.connect(UnroutableHost, 9))
    blocked.thread.join(SettleMillis)
    assume(blocked.thread.isAlive, s"A connect to $UnroutableHost does not block here: ${blocked.join()}")
    blocked.thread.interrupt()
    assert(blocked.join().left.exists(_.isInstanceOf[InterruptedException]))
  }

  /** Milliseconds within which a connect that does not block ends. */
  private val SettleMillis = 500L
}
