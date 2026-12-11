package net.reactivecore.nativeio

import java.io.ByteArrayOutputStream
import java.net.{BindException, Inet4Address, Inet6Address, Socket}
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}

class TcpListenerSpec extends munit.FunSuite {

  test("echoes until the client half-closes") {
    withListener() { listener =>
      val server = new Fork({
        val connection = listener.accept()
        try {
          val received = readAll(connection)
          connection.write(received, 0, received.length)
        } finally {
          connection.close()
        }
      })
      val client = connect(listener)
      client.getOutputStream.write("hello".getBytes)
      client.shutdownOutput()
      assertEquals(new String(client.getInputStream.readAllBytes()), "hello")
      server.join().toTry.get
    }
  }

  test("writes more than the socket buffers hold") {
    val payload = Array.tabulate[Byte](8 * 1024 * 1024)(_.toByte)
    val options = ListenOptions(connection = ConnectionOptions(sendBufferSize = Some(4096)))
    withListener(options = options) { listener =>
      val server   = new Fork({
        val connection = listener.accept()
        try {
          connection.write(payload, 0, payload.length)
        } finally {
          connection.close()
        }
      })
      val received = connect(listener).getInputStream.readAllBytes()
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
          new Fork({
            val byte = new Array[Byte](1)
            connection.read(byte, 0, 1)
            connection.write(byte, 0, 1)
          })
        }
      })
      val clients = (0 until count).map(_ => connect(listener))
      try {
        clients.zipWithIndex.foreach { case (client, i) => client.getOutputStream.write(i) }
        clients.zipWithIndex.foreach { case (client, i) => assertEquals(client.getInputStream.read(), i & 0xff) }
      } finally {
        clients.foreach(_.close())
      }
    }
  }

  test("an interrupt ends a blocked read without consuming data") {
    withListener() { listener =>
      val client     = connect(listener)
      val connection = listener.accept()
      val buffer     = new Array[Byte](1)
      val blocked    = new Fork(connection.read(buffer, 0, 1))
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
    withListener() { listener =>
      connect(listener)
      val connection = listener.accept()
      val buffer     = new Array[Byte](1)
      val blocked    = new Fork(connection.read(buffer, 0, 1))
      blocked.awaitParked()
      connection.close()
      assert(blocked.join().left.exists(_.isInstanceOf[AsynchronousCloseException]))
      intercept[ClosedChannelException](connection.read(buffer, 0, 1))
    }
  }

  test("close wakes a blocked accept") {
    withListener() { listener =>
      val blocked = new Fork(listener.accept())
      blocked.awaitParked()
      listener.close()
      assert(blocked.join().left.exists(_.isInstanceOf[AsynchronousCloseException]))
    }
  }

  test("a dual-stack listener accepts IPv4 and IPv6 clients with their address family") {
    withListener(host = "::") { listener =>
      connect(listener, "127.0.0.1")
      assert(new Fork(listener.accept()).join().toTry.get.remoteAddress.getAddress.isInstanceOf[Inet4Address])
      connect(listener, "::1")
      assert(new Fork(listener.accept()).join().toTry.get.remoteAddress.getAddress.isInstanceOf[Inet6Address])
    }
  }

  test("binding a port in use throws BindException") {
    withListener() { listener =>
      intercept[BindException](TcpListener.bind("127.0.0.1", listener.localAddress.getPort))
    }
  }

  private def withListener[A](host: String = "127.0.0.1", options: ListenOptions = ListenOptions())(
      body: TcpListener => A
  ): A = {
    val listener = TcpListener.bind(host, 0, options)
    try {
      body(listener)
    } finally {
      listener.close()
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
