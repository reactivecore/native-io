package net.reactivecore.nativeio

import java.net.InetSocketAddress
import scala.concurrent.duration.{Duration, FiniteDuration}

/** A TCP connection, accepted by a [[TcpListener]] or opened with [[TcpConnection.connect]]. */
trait TcpConnection extends Connection {

  /** Returns the local end of the connection. */
  def localAddress: InetSocketAddress

  /** Returns the remote end of the connection; an IPv4 client of a dual-stack listener has an IPv4 address. */
  def remoteAddress: InetSocketAddress
}

/** Opens TCP connections. */
object TcpConnection {

  /**
   * Connects to a host, trying its addresses in order until one accepts; blocks until connected.
   *
   * @param host
   *   host name or IP address
   * @param port
   *   TCP port on the host
   * @param options
   *   configures the connection
   * @return
   *   the open connection
   * @throws java.net.UnknownHostException
   *   when `host` does not resolve
   * @throws java.net.SocketTimeoutException
   *   when the timeout of `options` has passed
   * @throws java.io.IOException
   *   when no address accepts: the failure of the last one, such as `ConnectException`
   * @throws InterruptedException
   *   when the thread is interrupted, without leaving an open socket
   */
  def connect(host: String, port: Int, options: ConnectOptions = ConnectOptions()): TcpConnection = {
    Connector.connect(host, port, options)
  }
}

/**
 * Configures an outgoing connection.
 *
 * @param connection
 *   options that accepted connections have as well
 * @param timeout
 *   longest time to look up the host and to try all its addresses, of which one that does not answer takes all that is
 *   left; `None` leaves it to the operating system
 */
final case class ConnectOptions(
    connection: TcpOptions = TcpOptions(),
    timeout: Option[FiniteDuration] = None
) {
  require(timeout.forall(_ > Duration.Zero), s"Timeout must be positive: $timeout")
}

/**
 * Configures the socket of a TCP connection.
 *
 * @param tcpNoDelay
 *   sends small writes at once instead of collecting them (`TCP_NODELAY`)
 * @param keepAlive
 *   probes an idle peer at intervals of the operating system, and ends the connection when it is gone (`SO_KEEPALIVE`)
 * @param sendBufferSize
 *   bytes of the send buffer; `None` keeps the operating system's default
 * @param receiveBufferSize
 *   bytes of the receive buffer; `None` keeps the operating system's default
 */
final case class TcpOptions(
    tcpNoDelay: Boolean = true,
    keepAlive: Boolean = false,
    sendBufferSize: Option[Int] = None,
    receiveBufferSize: Option[Int] = None
) {
  require(sendBufferSize.forall(_ > 0), s"Send buffer size must be positive: $sendBufferSize")
  require(receiveBufferSize.forall(_ > 0), s"Receive buffer size must be positive: $receiveBufferSize")
}
