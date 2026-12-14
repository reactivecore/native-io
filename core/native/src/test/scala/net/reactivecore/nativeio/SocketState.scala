package net.reactivecore.nativeio

import scala.scalanative.posix.sys.socket.{SOL_SOCKET, SO_KEEPALIVE}

import net.reactivecore.nativeio.posix.Sockets

/** Asks the operating system for the options of a socket. */
object SocketState {

  def keepAlive(connection: TcpConnection): Boolean = connection match {
    case connection: NativeTcpConnection =>
      connection.descriptor.use { fd =>
        Sockets.getOption(fd, level = SOL_SOCKET, name = SO_KEEPALIVE) != 0
      }
    case other                           => throw new AssertionError(s"Not a TCP socket: $other")
  }
}
