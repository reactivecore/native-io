package net.reactivecore.nativeio.http

import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.{ByteReader, Connection}

/**
 * `connection` after a switch of protocols. Reads through `input`, which returns what the HTTP layer read ahead and
 * then reads from `connection`; everything else goes to `connection` directly.
 */
private[http] final class SwitchedConnection(input: ByteReader, connection: Connection) extends Connection {

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = input.read(buffer, offset, length)

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = connection.write(buffer, offset, length)

  def readDeadline: Option[Deadline] = connection.readDeadline

  def readDeadline_=(deadline: Option[Deadline]): Unit = connection.readDeadline = deadline

  def writeDeadline: Option[Deadline] = connection.writeDeadline

  def writeDeadline_=(deadline: Option[Deadline]): Unit = connection.writeDeadline = deadline

  def shutdownOutput(): Unit = connection.shutdownOutput()

  def close(): Unit = connection.close()
}
