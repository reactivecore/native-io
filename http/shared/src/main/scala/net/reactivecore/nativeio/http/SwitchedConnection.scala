package net.reactivecore.nativeio.http

import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.{ByteReader, Connection}

/**
 * A connection after a switch of protocols.
 *
 * @param input
 *   reads what the HTTP layer read ahead, then from `connection`
 * @param hasBuffered
 *   returns whether bytes the HTTP layer read ahead wait in `input`
 * @param connection
 *   the underlying connection; takes everything but reading
 */
private[http] final class SwitchedConnection(input: ByteReader, hasBuffered: () => Boolean, connection: Connection)
    extends Connection {

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = input.read(buffer, offset, length)

  def isReadable: Boolean = hasBuffered() || connection.isReadable

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = connection.write(buffer, offset, length)

  def readDeadline: Option[Deadline] = connection.readDeadline

  def readDeadline_=(deadline: Option[Deadline]): Unit = connection.readDeadline = deadline

  def writeDeadline: Option[Deadline] = connection.writeDeadline

  def writeDeadline_=(deadline: Option[Deadline]): Unit = connection.writeDeadline = deadline

  def shutdownOutput(): Unit = connection.shutdownOutput()

  def close(): Unit = connection.close()
}
