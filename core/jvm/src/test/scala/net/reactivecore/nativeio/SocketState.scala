package net.reactivecore.nativeio

import java.net.StandardSocketOptions
import java.nio.channels.SocketChannel

/** Reads and changes options of a socket in the operating system. */
object SocketState {

  def keepAlive(connection: TcpConnection): Boolean = {
    channel(connection).getOption(StandardSocketOptions.SO_KEEPALIVE).booleanValue
  }

  /** Closes `connection` with a reset instead of the end of the stream. */
  def reset(connection: TcpConnection): Unit = {
    channel(connection).setOption(StandardSocketOptions.SO_LINGER, Integer.valueOf(0))
    connection.close()
  }

  private def channel(connection: TcpConnection): SocketChannel = connection match {
    case connection: JvmTcpConnection => connection.channel
    case other                        => throw new AssertionError(s"Not a TCP socket: $other")
  }
}
