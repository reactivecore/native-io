package net.reactivecore.nativeio

import java.io.ByteArrayOutputStream
import scala.util.Using

/** Opens listeners and connections for tests and moves bytes over them. */
object TestConnections {

  /** An address of TEST-NET-1 (RFC 5737), never routed: a connect to it waits for an answer that does not come. */
  val UnroutableHost = "192.0.2.1"

  /** Milliseconds until a deadline that a test waits for. */
  val ShortMillis = 50L

  /** Runs `body` with a listener on a free port of `host`, closing it afterwards. */
  def withListener[A](host: String = "127.0.0.1", options: ListenOptions = ListenOptions())(
      body: TcpListener => A
  ): A = {
    Using.resource(TcpListener.bind(host, 0, options))(body)
  }

  /** Connects to the port of `listener` on `host`. */
  def connect(listener: TcpListener, host: String = "127.0.0.1"): TcpConnection = {
    TcpConnection.connect(host, listener.localAddress.getPort)
  }

  /** Waits until `connection` is readable; fails when it does not become so within `Fork.TimeoutMillis`. */
  def awaitReadable(connection: Connection): Unit = {
    val deadline = System.currentTimeMillis() + Fork.TimeoutMillis
    while (!connection.isReadable) {
      if (System.currentTimeMillis() > deadline) {
        throw new AssertionError(s"Not readable within ${Fork.TimeoutMillis} ms")
      }
      Thread.sleep(1)
    }
  }

  /** Writes all of `bytes`. */
  def writeAll(writer: ByteWriter, bytes: Array[Byte]): Unit = writer.write(bytes, 0, bytes.length)

  /** Reads one byte; fails at the end of the stream. */
  def readByte(reader: ByteReader): Byte = {
    val buffer = new Array[Byte](1)
    if (reader.read(buffer, 0, 1) < 0) {
      throw new AssertionError("Unexpected end of stream")
    }
    buffer(0)
  }

  /** Reads `count` bytes; fails when the stream ends before. */
  def readExactly(reader: ByteReader, count: Int): Array[Byte] = {
    val result   = new Array[Byte](count)
    var position = 0
    while (position < count) {
      val read = reader.read(result, position, count - position)
      if (read < 0) {
        throw new AssertionError(s"Stream ended after $position of $count bytes")
      }
      position += read
    }
    result
  }

  /** Reads until the end of the stream. */
  def readAll(reader: ByteReader): Array[Byte] = {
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
