package net.reactivecore.nativeio

/** A source of bytes. */
trait ByteReader {

  /**
   * Reads up to `length` bytes into `buffer` from `offset`, blocking until at least one byte is available.
   *
   * Returns the number of bytes read, `-1` at the end of the stream, or `0` if `length` is `0`. Throws
   * `InterruptedException` when the thread is interrupted, without consuming data.
   */
  def read(buffer: Array[Byte], offset: Int, length: Int): Int
}
