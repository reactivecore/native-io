package net.reactivecore.nativeio

/** One byte or the end of the stream, read ahead of the next read; not thread-safe. */
private[nativeio] final class ReadAhead {
  private val buffer = new Array[Byte](1)

  // The count of the read ahead: 1 for a byte, -1 for the end of the stream, 0 for nothing
  private var count = 0

  /** Whether nothing was read ahead. */
  def isEmpty: Boolean = count == 0

  /**
   * Reads ahead with `read`, which must not block, unless something was read ahead already.
   *
   * @param read
   *   reads into a buffer at an offset up to a length, as `ByteReader.read`, and returns `0` when nothing is there
   * @return
   *   whether a byte or the end of the stream was read ahead
   */
  def fill(read: (Array[Byte], Int, Int) => Int): Boolean = {
    if (isEmpty) {
      count = read(buffer, 0, 1)
    }
    !isEmpty
  }

  /**
   * Moves what was read ahead into `target`, as a read of one byte would.
   *
   * @return
   *   `1` after copying a byte to `target` at `offset`, or `-1` for the end of the stream
   */
  def take(target: Array[Byte], offset: Int): Int = {
    val result = count
    count = 0
    if (result > 0) {
      target(offset) = buffer(0)
    }
    result
  }
}
