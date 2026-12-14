package net.reactivecore.nativeio

import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel

import net.reactivecore.nativeio.poll.Interest

private[nativeio] final class JvmTcpConnection(val channel: SocketChannel) extends TcpConnection {

  val localAddress: InetSocketAddress  = channel.getLocalAddress.asInstanceOf[InetSocketAddress]
  val remoteAddress: InetSocketAddress = channel.getRemoteAddress.asInstanceOf[InetSocketAddress]

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    val target = ByteBuffer.wrap(buffer, offset, length)
    if (length == 0) {
      0
    } else {
      var count = channel.read(target)
      while (count == 0) {
        TcpPlatform.poller.await(channel, Interest.Read)
        count = channel.read(target)
      }
      count
    }
  }

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    val source = ByteBuffer.wrap(buffer, offset, length)
    while (source.hasRemaining) {
      if (channel.write(source) == 0) {
        TcpPlatform.poller.await(channel, Interest.Write)
      }
    }
  }

  def shutdownOutput(): Unit = channel.shutdownOutput()

  def close(): Unit = TcpPlatform.close(channel)
}
