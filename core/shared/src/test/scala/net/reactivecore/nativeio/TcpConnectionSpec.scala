package net.reactivecore.nativeio

import java.net.{ConnectException, InetAddress, UnknownHostException}
import scala.util.Using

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
      val options = ConnectionOptions(keepAlive = keepAlive)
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
      Using.resource(Connector.connectFirst(addresses, listener.localAddress.getPort, ConnectOptions())) { connection =>
        assertEquals(connection.remoteAddress.getAddress, InetAddress.getByName("127.0.0.1"))
      }
    }
  }

  test("throws the last failure with the earlier ones suppressed") {
    val port      = withListener()(_.localAddress.getPort)
    val addresses = List.fill(2)(InetAddress.getByName("127.0.0.1"))
    val failure   = intercept[ConnectException](Connector.connectFirst(addresses, port, ConnectOptions()))
    assertEquals(failure.getSuppressed.length, 1)
  }

  test("an interrupt ends a blocked connect") {
    val blocked = new Fork(TcpConnection.connect(UnroutableHost, 9))
    blocked.thread.join(SettleMillis)
    assume(blocked.thread.isAlive, s"A connect to $UnroutableHost does not block here: ${blocked.join()}")
    blocked.thread.interrupt()
    assert(blocked.join().left.exists(_.isInstanceOf[InterruptedException]))
  }

  /** An address of TEST-NET-1 (RFC 5737), never routed: a connect to it waits for an answer that does not come. */
  private val UnroutableHost = "192.0.2.1"

  /** Milliseconds within which a connect that does not block ends. */
  private val SettleMillis = 500L
}
