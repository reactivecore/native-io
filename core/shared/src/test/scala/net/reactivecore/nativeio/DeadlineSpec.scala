package net.reactivecore.nativeio

import java.net.{InetAddress, SocketTimeoutException}
import java.nio.channels.ClosedChannelException
import java.util.concurrent.CountDownLatch
import scala.concurrent.duration._
import scala.util.Using

import net.reactivecore.nativeio.TestConnections._

class DeadlineSpec extends munit.FunSuite {

  test("a read that times out consumes nothing and leaves the connection usable") {
    withEnds { (client, server) =>
      server.readDeadline = soon()
      assertTimesOut(readByte(server))
      writeAll(client, Array('x'.toByte))
      server.readDeadline = None
      assertEquals(readByte(server), 'x'.toByte)
    }
  }

  test("a blocked read gets data that arrives before its deadline") {
    withEnds { (client, server) =>
      server.readDeadline = later()
      val blocked = new Fork(readByte(server))
      Thread.sleep(ShortMillis)
      writeAll(client, Array('x'.toByte))
      assertEquals(blocked.join(), Right('x'.toByte))
    }
  }

  test("a passed deadline ends reads of available data without consuming it") {
    withEnds { (client, server) =>
      writeAll(client, "ab".getBytes)
      assertEquals(readByte(server), 'a'.toByte)
      server.readDeadline = passed()
      assertTimesOut(readByte(server))
      server.readDeadline = later()
      assertEquals(readByte(server), 'b'.toByte)
    }
  }

  test("a write to a peer that does not read times out, part of it may be sent") {
    val payload = new Array[Byte](32 * 1024 * 1024)
    withEnds { (client, server) =>
      server.writeDeadline = soon()
      assertTimesOut(writeAll(server, payload))
      server.close()
      assert(readAll(client).length < payload.length)
    }
  }

  test("a passed deadline ends writes before they send anything") {
    withEnds { (client, server) =>
      server.writeDeadline = passed()
      assertTimesOut(writeAll(server, "a".getBytes))
      server.writeDeadline = None
      writeAll(server, "b".getBytes)
      assertEquals(readByte(client), 'b'.toByte)
    }
  }

  test("reads and writes have separate deadlines, none at first") {
    withEnds { (client, server) =>
      assertEquals((server.readDeadline, server.writeDeadline), (None, None))
      val deadline = passed()
      server.readDeadline = deadline
      assertEquals((server.readDeadline, server.writeDeadline), (deadline, None))
      writeAll(server, "a".getBytes)
      assertEquals(readByte(client), 'a'.toByte)
    }
  }

  test("a closed connection or listener counts before a passed deadline") {
    withEnds { (_, server) =>
      server.readDeadline = passed()
      server.close()
      intercept[ClosedChannelException](readByte(server))
    }
    val listener = TcpListener.bind("127.0.0.1", 0)
    listener.close()
    intercept[ClosedChannelException](listener.accept(passed()))
  }

  test("an accept that times out leaves the listener usable") {
    withListener() { listener =>
      assertTimesOut(listener.accept(soon()))
      Using.resource(connect(listener)) { client =>
        assertTimesOut(listener.accept(passed()))
        Using.resource(listener.accept(later())) { server =>
          assertEquals(server.remoteAddress, client.localAddress)
        }
      }
    }
  }

  test("a connect without an answer times out") {
    val options = ConnectOptions(timeout = Some(ShortMillis.millis))
    val result  = new Fork(TcpConnection.connect(UnroutableHost, 9, options)).join()
    assume(!result.left.exists(_.isInstanceOf[java.net.SocketException]), s"No connect blocks here: $result")
    assert(result.left.exists(_.isInstanceOf[SocketTimeoutException]), result)
  }

  test("a passed deadline ends a connect before it tries an address") {
    withListener() { listener =>
      val addresses = List(InetAddress.getByName("127.0.0.1"))
      val port      = listener.localAddress.getPort
      assertTimesOut(Connector.connectFirst(addresses, port, ConnectionOptions(), passed()))
    }
  }

  test("a lookup that does not return times out") {
    val release  = new CountDownLatch(1)
    val resolver = new Resolver(_ => { release.await(); Array.empty })
    assertTimesOut(resolver.resolve("example.org", soon()))
    release.countDown()
  }

  private def soon(): Option[Deadline]   = Some(ShortMillis.millis.fromNow)
  private def later(): Option[Deadline]  = Some(Fork.TimeoutMillis.millis.fromNow)
  private def passed(): Option[Deadline] = Some(Deadline.now - 1.second)

  private def assertTimesOut(body: => Any): Unit = {
    val result = new Fork(body).join()
    assert(result.left.exists(_.isInstanceOf[SocketTimeoutException]), result)
  }

  /** Runs `body` with a client and its accepted connection. */
  private def withEnds(body: (TcpConnection, TcpConnection) => Unit): Unit = {
    withListener() { listener =>
      Using.Manager { use =>
        val client = use(connect(listener))
        body(client, use(listener.accept()))
      }.get
    }
  }

  /** Milliseconds until a deadline that a test waits for. */
  private val ShortMillis = 50L
}
