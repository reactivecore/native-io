package net.reactivecore.nativeio

import java.net.StandardSocketOptions

/** Asks the operating system for the options of a socket. */
object SocketState {

  def keepAlive(connection: TcpConnection): Boolean = connection match {
    case connection: JvmTcpConnection =>
      connection.channel.getOption(StandardSocketOptions.SO_KEEPALIVE).booleanValue
    case other                        => throw new AssertionError(s"Not a TCP socket: $other")
  }
}
