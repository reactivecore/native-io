package net.reactivecore.nativeio

import java.net.InetSocketAddress
import scala.concurrent.duration.Deadline

/** A listening TCP socket. */
trait TcpListener extends AutoCloseable {

  /** Returns the address the listener is bound to, with the actual port when bound to port `0`. */
  def localAddress: InetSocketAddress

  /**
   * Accepts the next connection, blocking until a client connects.
   *
   * @param deadline
   *   ends the waiting, such as `Some(30.seconds.fromNow)`; `None` waits without a limit in time
   * @return
   *   the accepted connection
   * @throws java.net.SocketTimeoutException
   *   when the deadline has passed, without accepting a connection, also when one is waiting
   * @throws InterruptedException
   *   when the thread is interrupted
   * @throws java.nio.channels.AsynchronousCloseException
   *   when the listener is closed meanwhile
   * @throws java.nio.channels.ClosedChannelException
   *   when the listener was closed before
   */
  def accept(deadline: Option[Deadline] = None): TcpConnection

  /**
   * Closes the listener; a thread blocked in `accept` gets an `AsynchronousCloseException`.
   *
   * The listener no longer holds its port once this returns. Waits for that without regard to interrupts, which stay
   * set. Without `reuseAddress` in [[ListenOptions]], accepted connections may still keep the port from being bound.
   */
  def close(): Unit
}

/** Binds [[TcpListener]]s. */
object TcpListener {

  /**
   * Binds a listener to an address.
   *
   * @param host
   *   host name or IP address to listen on; `::` listens on IPv6 and IPv4
   * @param port
   *   TCP port to listen on; `0` picks a free one
   * @param options
   *   configures the listener and the connections it accepts
   * @return
   *   the listener, ready to accept
   * @throws java.net.BindException
   *   when the address is in use
   * @throws java.net.UnknownHostException
   *   when `host` does not resolve
   * @throws java.io.IOException
   *   when the socket cannot be opened or configured
   */
  def bind(host: String, port: Int, options: ListenOptions = ListenOptions()): TcpListener = {
    TcpPlatform.bind(host, port, options)
  }
}

/**
 * Configures a listener and the connections it accepts.
 *
 * @param reuseAddress
 *   allows binding while earlier connections of the address still linger (`SO_REUSEADDR`)
 * @param backlog
 *   length of the queue of connections not yet accepted, at least 1; the operating system may limit it
 * @param connection
 *   options of the accepted connections
 */
final case class ListenOptions(
    reuseAddress: Boolean = true,
    backlog: Int = ListenOptions.DefaultBacklog,
    connection: TcpOptions = TcpOptions()
) {
  require(backlog > 0, s"Backlog must be positive: $backlog")
}

/** Defaults of [[ListenOptions]]. */
object ListenOptions {

  /** Default length of the queue of connections not yet accepted. */
  val DefaultBacklog: Int = 128
}
