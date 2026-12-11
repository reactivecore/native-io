package net.reactivecore.nativeio

import java.net.InetSocketAddress

import scala.scalanative.posix.errno.{ECONNABORTED, EINTR}
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.unistd

import net.reactivecore.nativeio.poll.Interest
import net.reactivecore.nativeio.posix.{Descriptor, Sockets}

private[nativeio] final class NativeTcpListener(descriptor: Descriptor, options: ConnectionOptions)
    extends TcpListener {

  val localAddress: InetSocketAddress = Sockets.localAddress(descriptor.fd)

  def accept(): TcpConnection = {
    val accepted = descriptor
      .retrying(Interest.Read, "accept", code => code == EINTR || code == ECONNABORTED) { fd =>
        socket.accept(fd, null, null).toLong
      }
      .toInt
    try {
      Sockets.prepare(accepted)
      Sockets.configure(accepted, options)
      new NativeTcpConnection(new Descriptor(accepted, TcpPlatform.poller))
    } catch {
      case e: Throwable =>
        unistd.close(accepted)
        throw e
    }
  }

  def close(): Unit = descriptor.close()
}
