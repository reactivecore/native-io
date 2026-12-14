package net.reactivecore.nativeio

/** A source of bytes. */
trait ByteReader {

  /**
   * Reads bytes, blocking until at least one is available.
   *
   * @param buffer
   *   takes the bytes
   * @param offset
   *   position of the first byte in `buffer`
   * @param length
   *   most bytes to read
   * @return
   *   the number of bytes read, `-1` at the end of the stream, or `0` if `length` is `0`
   * @throws InterruptedException
   *   when the thread is interrupted, without consuming data
   */
  def read(buffer: Array[Byte], offset: Int, length: Int): Int
}
