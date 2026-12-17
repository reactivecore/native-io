package net.reactivecore.nativeio.http

import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.{ByteReader, Connection}

/** `connection` after a switch of protocols: reads from `input`, which holds what the HTTP layer received ahead. */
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
