package net.reactivecore.nativeio

/**
 * A bidirectional byte stream, such as a TCP connection.
 *
 * One thread may read while another writes. A read or write on a closed connection throws `ClosedChannelException`.
 */
trait Connection extends ByteReader with ByteWriter with AutoCloseable {

  /** Ends the outgoing direction; the peer reads the end of the stream, while reading here goes on. */
  def shutdownOutput(): Unit

  /** Closes the connection; a thread blocked in `read` or `write` gets an `AsynchronousCloseException`. */
  def close(): Unit
}
