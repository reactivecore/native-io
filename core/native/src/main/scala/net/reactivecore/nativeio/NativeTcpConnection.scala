package net.reactivecore.nativeio

import java.net.InetSocketAddress
import java.nio.channels.ClosedChannelException
import java.util.Objects

import scala.concurrent.duration.Deadline
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.sys.socket.{MSG_NOSIGNAL, MSG_PEEK, SHUT_WR, recv, send, shutdown}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.poll.Interest
import net.reactivecore.nativeio.posix.{Descriptor, Errno, Sockets}

private[nativeio] final class NativeTcpConnection(val descriptor: Descriptor, val remoteAddress: InetSocketAddress)
    extends TcpConnection {

  val localAddress: InetSocketAddress = Sockets.localAddress(descriptor.fd)

  @volatile var readDeadline: Option[Deadline]  = None
  @volatile var writeDeadline: Option[Deadline] = None

  // The error code `isReadable` found, which the operating system reports only once; used by reads and `isReadable`
  private var readFailure = Option.empty[Int]

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    if (length == 0) {
      0
    } else {
      val count = descriptor.retrying(Interest.Read, "recv", readDeadline) { fd =>
        readFailure.foreach(code => throw Errno.exception("recv", code))
        recv(fd, buffer.at(offset), length.toUSize, 0).toLong
      }
      if (count == 0) -1 else count.toInt
    }
  }

  def isReadable: Boolean = {
    try {
      descriptor.use { fd =>
        val byte   = stackalloc[Byte]()
        var result = recv(fd, byte, 1.toUSize, MSG_PEEK)
        while (result < 0 && Errno.current == EINTR) {
          result = recv(fd, byte, 1.toUSize, MSG_PEEK)
        }
        if (result < 0) {
          val code = Errno.current
          if (!Errno.wouldBlock(code)) {
            readFailure = Some(code)
          }
        }
        result >= 0 || readFailure.isDefined
      }
    } catch {
      case _: ClosedChannelException => true
    }
  }

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    val deadline = writeDeadline
    val end      = offset + length
    var position = offset
    while (position < end) {
      position += descriptor
        .retrying(Interest.Write, "send", deadline) { fd =>
          send(fd, buffer.at(position), (end - position).toUSize, MSG_NOSIGNAL).toLong
        }
        .toInt
    }
  }

  def shutdownOutput(): Unit = {
    descriptor.use { fd =>
      Errno.check(shutdown(fd, SHUT_WR), "shutdown")
    }
  }

  def close(): Unit = descriptor.close()
}
