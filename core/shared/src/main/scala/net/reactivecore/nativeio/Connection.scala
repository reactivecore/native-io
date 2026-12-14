package net.reactivecore.nativeio

import scala.concurrent.duration.Deadline

/**
 * A bidirectional byte stream, such as a TCP connection.
 *
 * One thread may read while another writes. A read or write on a closed connection throws `ClosedChannelException`.
 *
 * Reads and writes have no limit in time unless a deadline is set. Once it has passed, they throw a
 * `java.net.SocketTimeoutException`, also when they would not have to wait:
 *
 *   - A read consumes nothing then; reading can go on with a later deadline.
 *   - A write may have written part of the bytes.
 */
trait Connection extends ByteReader with ByteWriter with AutoCloseable {

  /** Returns the deadline of reads, also when it has passed, or `None` when there is none. */
  def readDeadline: Option[Deadline]

  /**
   * Sets the deadline of reads that begin from now on; can be called from any thread.
   *
   * @param deadline
   *   the deadline, such as `Some(30.seconds.fromNow)`, or `None` to read without a limit in time
   */
  def readDeadline_=(deadline: Option[Deadline]): Unit

  /** Returns the deadline of writes, also when it has passed, or `None` when there is none. */
  def writeDeadline: Option[Deadline]

  /**
   * Sets the deadline of writes that begin from now on; can be called from any thread.
   *
   * @param deadline
   *   the deadline, such as `Some(30.seconds.fromNow)`, or `None` to write without a limit in time
   */
  def writeDeadline_=(deadline: Option[Deadline]): Unit

  /** Ends the outgoing direction; the peer reads the end of the stream, while reading here goes on. */
  def shutdownOutput(): Unit

  /** Closes the connection; a thread blocked in `read` or `write` gets an `AsynchronousCloseException`. */
  def close(): Unit
}
