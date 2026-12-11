package net.reactivecore.nativeio

/** A sink of bytes. */
trait ByteWriter {

  /**
   * Writes all `length` bytes of `buffer` from `offset`, blocking while the sink is full.
   *
   * Throws `InterruptedException` when the thread is interrupted; part of the bytes may then already be written.
   */
  def write(buffer: Array[Byte], offset: Int, length: Int): Unit
}
