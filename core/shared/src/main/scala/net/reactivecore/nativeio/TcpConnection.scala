package net.reactivecore.nativeio

import java.net.InetSocketAddress

/**
 * A TCP connection.
 *
 * One thread may read while another writes. A read or write on a closed connection throws `ClosedChannelException`.
 */
trait TcpConnection extends ByteReader with ByteWriter with AutoCloseable {

  /** Returns the local end of the connection. */
  def localAddress: InetSocketAddress

  /** Returns the remote end of the connection; an IPv4 client of a dual-stack listener has an IPv4 address. */
  def remoteAddress: InetSocketAddress

  /** Ends the outgoing direction; the peer reads the end of the stream, while reading here goes on. */
  def shutdownOutput(): Unit

  /** Closes the connection; a thread blocked in `read` or `write` gets an `AsynchronousCloseException`. */
  def close(): Unit
}

/** Configures a TCP connection; a buffer size of `None` keeps the operating system's default. */
case class ConnectionOptions(
    tcpNoDelay: Boolean = true,
    sendBufferSize: Option[Int] = None,
    receiveBufferSize: Option[Int] = None
) {
  require(sendBufferSize.forall(_ > 0), s"Send buffer size must be positive: $sendBufferSize")
  require(receiveBufferSize.forall(_ > 0), s"Receive buffer size must be positive: $receiveBufferSize")
}
