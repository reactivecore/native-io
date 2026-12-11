package net.reactivecore.nativeio

import java.net.InetSocketAddress
import java.util.Objects

import scala.scalanative.posix.sys.socket.{MSG_NOSIGNAL, SHUT_WR, recv, send, shutdown}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.poll.Interest
import net.reactivecore.nativeio.posix.{Descriptor, Errno, Sockets}

private[nativeio] final class NativeTcpConnection(descriptor: Descriptor) extends TcpConnection {

  val localAddress: InetSocketAddress  = Sockets.localAddress(descriptor.fd)
  val remoteAddress: InetSocketAddress = Sockets.remoteAddress(descriptor.fd)

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    if (length == 0) {
      0
    } else {
      val count = descriptor.retrying(Interest.Read, "recv") { fd =>
        recv(fd, buffer.at(offset), length.toUSize, 0).toLong
      }
      if (count == 0) -1 else count.toInt
    }
  }

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    val end      = offset + length
    var position = offset
    while (position < end) {
      position += descriptor
        .retrying(Interest.Write, "send") { fd =>
          send(fd, buffer.at(position), (end - position).toUSize, MSG_NOSIGNAL).toLong
        }
        .toInt
    }
  }

  def shutdownOutput(): Unit = descriptor.use(fd => Errno.check(shutdown(fd, SHUT_WR), "shutdown"))

  def close(): Unit = descriptor.close()
}
