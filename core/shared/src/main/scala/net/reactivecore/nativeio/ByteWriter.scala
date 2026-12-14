package net.reactivecore.nativeio

/** A sink of bytes. */
trait ByteWriter {

  /**
   * Writes all given bytes, blocking while the sink is full.
   *
   * @param buffer
   *   holds the bytes
   * @param offset
   *   position of the first byte in `buffer`
   * @param length
   *   number of bytes to write
   * @throws InterruptedException
   *   when the thread is interrupted; part of the bytes may then already be written
   */
  def write(buffer: Array[Byte], offset: Int, length: Int): Unit
}
