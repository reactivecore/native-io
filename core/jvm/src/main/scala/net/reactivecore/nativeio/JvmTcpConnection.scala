package net.reactivecore.nativeio

import java.io.IOException
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.poll.Interest

private[nativeio] final class JvmTcpConnection(val channel: SocketChannel) extends TcpConnection {

  val localAddress: InetSocketAddress  = channel.getLocalAddress.asInstanceOf[InetSocketAddress]
  val remoteAddress: InetSocketAddress = channel.getRemoteAddress.asInstanceOf[InetSocketAddress]

  @volatile var readDeadline: Option[Deadline]  = None
  @volatile var writeDeadline: Option[Deadline] = None

  // Used by reads and `isReadable`, which never run at once
  private val readAhead = new ReadAhead()

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    val target = ByteBuffer.wrap(buffer, offset, length)
    if (length == 0) {
      0
    } else {
      val deadline = readDeadline
      TcpPlatform.checkUsable(channel, deadline)
      if (!readAhead.isEmpty) {
        readAhead.take(buffer, offset)
      } else {
        var count = channel.read(target)
        while (count == 0) {
          TcpPlatform.poller.await(channel, Interest.Read, deadline)
          count = channel.read(target)
        }
        count
      }
    }
  }

  def isReadable: Boolean = {
    try {
      !channel.isOpen || readAhead.fill((buffer, offset, length) =>
        channel.read(ByteBuffer.wrap(buffer, offset, length))
      )
    } catch {
      case _: IOException => true
    }
  }

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    val source   = ByteBuffer.wrap(buffer, offset, length)
    val deadline = writeDeadline
    while (source.hasRemaining) {
      TcpPlatform.checkUsable(channel, deadline)
      if (channel.write(source) == 0) {
        TcpPlatform.poller.await(channel, Interest.Write, deadline)
      }
    }
  }

  def shutdownOutput(): Unit = channel.shutdownOutput()

  def close(): Unit = TcpPlatform.close(channel)
}
