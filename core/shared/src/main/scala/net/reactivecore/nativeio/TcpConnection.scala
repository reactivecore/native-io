package net.reactivecore.nativeio

import java.net.InetSocketAddress

/** A TCP connection, accepted by a `TcpListener` or opened with `TcpConnection.connect`. */
trait TcpConnection extends Connection {

  /** Returns the local end of the connection. */
  def localAddress: InetSocketAddress

  /** Returns the remote end of the connection; an IPv4 client of a dual-stack listener has an IPv4 address. */
  def remoteAddress: InetSocketAddress
}

/** Opens TCP connections. */
object TcpConnection {

  /**
   * Connects to `port` of `host`, trying its addresses in order until one accepts; blocks until connected.
   *
   * Throws `UnknownHostException` when `host` does not resolve, the last address's `IOException` (such as
   * `ConnectException`) when no address accepts, and `InterruptedException` when the thread is interrupted, without
   * leaving an open socket.
   */
  def connect(host: String, port: Int, options: ConnectOptions = ConnectOptions()): TcpConnection = {
    Connector.connect(host, port, options)
  }
}

/** Configures an outgoing connection. */
case class ConnectOptions(connection: ConnectionOptions = ConnectionOptions())

/** Configures a TCP connection; a buffer size of `None` keeps the operating system's default. */
case class ConnectionOptions(
    tcpNoDelay: Boolean = true,
    sendBufferSize: Option[Int] = None,
    receiveBufferSize: Option[Int] = None
) {
  require(sendBufferSize.forall(_ > 0), s"Send buffer size must be positive: $sendBufferSize")
  require(receiveBufferSize.forall(_ > 0), s"Receive buffer size must be positive: $receiveBufferSize")
}
