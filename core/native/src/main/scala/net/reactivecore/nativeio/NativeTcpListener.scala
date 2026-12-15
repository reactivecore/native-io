package net.reactivecore.nativeio

import java.io.IOException
import java.net.InetSocketAddress

import scala.annotation.tailrec
import scala.concurrent.duration.Deadline
import scala.scalanative.posix.errno.{ECONNABORTED, EINTR}
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.unistd

import net.reactivecore.nativeio.poll.Interest
import net.reactivecore.nativeio.posix.{AddressBuffer, Descriptor, Sockets}

private[nativeio] final class NativeTcpListener(descriptor: Descriptor, options: ConnectionOptions)
    extends TcpListener {

  val localAddress: InetSocketAddress = Sockets.localAddress(descriptor.fd)

  /** Accepts the next connection; skips one whose setup fails, such as one the client already reset. */
  @tailrec
  def accept(deadline: Option[Deadline]): TcpConnection = {
    val remote     = new AddressBuffer()
    val accepted   = descriptor
      .retrying(Interest.Read, "accept", deadline, code => code == EINTR || code == ECONNABORTED) { fd =>
        val result = remote.runWithBuffer { (address, length) =>
          socket.accept(fd, address, length)
        }
        result.toLong
      }
      .toInt
    val connection =
      try {
        Sockets.prepare(accepted)
        Sockets.configure(accepted, options)
        Some(new NativeTcpConnection(new Descriptor(accepted, TcpPlatform.poller), remote.decode()))
      } catch {
        case _: IOException =>
          unistd.close(accepted)
          None
      }
    connection match {
      case Some(connection) => connection
      case None             => accept(deadline)
    }
  }

  def close(): Unit = descriptor.closeAndAwaitRelease()
}
