package net.reactivecore.nativeio

import scala.scalanative.posix.sys.socket.{SOL_SOCKET, SO_KEEPALIVE, SO_LINGER, linger, setsockopt}
import scala.scalanative.unsafe._

import net.reactivecore.nativeio.posix.{Descriptor, Errno, Sockets}

/** Reads and changes options of a socket in the operating system. */
object SocketState {

  def keepAlive(connection: TcpConnection): Boolean = {
    descriptor(connection).use { fd =>
      Sockets.getOption(fd, level = SOL_SOCKET, name = SO_KEEPALIVE) != 0
    }
  }

  /** Closes `connection` with a reset instead of the end of the stream. */
  def reset(connection: TcpConnection): Unit = {
    descriptor(connection).use { fd =>
      val option = stackalloc[linger]()
      option._1 = 1
      option._2 = 0
      Errno.check(setsockopt(fd, SOL_SOCKET, SO_LINGER, option, sizeof[linger].toUInt), "setsockopt")
    }
    connection.close()
  }

  private def descriptor(connection: TcpConnection): Descriptor = connection match {
    case connection: NativeTcpConnection => connection.descriptor
    case other                           => throw new AssertionError(s"Not a TCP socket: $other")
  }
}
