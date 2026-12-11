package net.reactivecore.nativeio

import java.net.InetSocketAddress

/** A listening TCP socket. */
trait TcpListener extends AutoCloseable {

  /** Returns the address the listener is bound to, with the actual port when bound to port `0`. */
  def localAddress: InetSocketAddress

  /**
   * Accepts the next connection, blocking until a client connects.
   *
   * Throws `InterruptedException` when the thread is interrupted, `AsynchronousCloseException` when the listener is
   * closed meanwhile and `ClosedChannelException` when it was closed before.
   */
  def accept(): TcpConnection

  /** Closes the listener; a thread blocked in `accept` gets an `AsynchronousCloseException`. */
  def close(): Unit
}

object TcpListener {

  /**
   * Binds a listener to `host` and `port`; port `0` picks a free port, host `::` listens on IPv6 and IPv4.
   *
   * Throws `BindException` when the address is in use and `UnknownHostException` when `host` does not resolve.
   */
  def bind(host: String, port: Int, options: ListenOptions = ListenOptions()): TcpListener = {
    TcpPlatform.bind(host, port, options)
  }
}

/** Configures a listener and the connections it accepts. */
case class ListenOptions(
    reuseAddress: Boolean = true,
    backlog: Int = ListenOptions.DefaultBacklog,
    connection: ConnectionOptions = ConnectionOptions()
)

object ListenOptions {

  /** Length of the queue of connections not yet accepted. */
  val DefaultBacklog: Int = 128
}
