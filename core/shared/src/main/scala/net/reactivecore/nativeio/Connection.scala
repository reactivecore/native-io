package net.reactivecore.nativeio

import scala.concurrent.duration.Deadline

/**
 * A bidirectional byte stream, such as a TCP connection.
 *
 * One thread may read while another writes. Reads and writes have no limit in time unless a deadline is set. Once it
 * has passed, they fail, also when they would not have to wait.
 */
trait Connection extends ByteReader with ByteWriter with AutoCloseable {

  /**
   * Reads bytes, blocking until at least one is available.
   *
   * @return
   *   the number of bytes read, `-1` at the end of the stream, or `0` if `length` is `0`
   * @throws java.net.SocketTimeoutException
   *   when `readDeadline` has passed, without consuming data; reading can go on with a later deadline
   * @throws InterruptedException
   *   when the thread is interrupted, without consuming data
   * @throws java.nio.channels.ClosedChannelException
   *   when the connection is closed
   */
  def read(buffer: Array[Byte], offset: Int, length: Int): Int

  /**
   * Writes all given bytes, blocking while the connection cannot take them.
   *
   * @throws java.net.SocketTimeoutException
   *   when `writeDeadline` has passed; part of the bytes may then already be written
   * @throws InterruptedException
   *   when the thread is interrupted; part of the bytes may then already be written
   * @throws java.nio.channels.ClosedChannelException
   *   when the connection is closed
   */
  def write(buffer: Array[Byte], offset: Int, length: Int): Unit

  /**
   * Returns whether a read would return at once: bytes or the end of the stream are waiting, a read fails, or the
   * connection is closed. Never blocks. Counts as a read: it must not run while another thread reads.
   */
  def isReadable: Boolean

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
