package net.reactivecore.nativeio.tls.apple

import scala.scalanative.libc.{stdlib, string}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** A growing queue of bytes in native memory, for callbacks that get a plain pointer. */
private[apple] object ByteQueue {

  /** Memory, its capacity, and the positions of the first byte and after the last one. */
  type ByteQueue = CStruct4[Ptr[Byte], CSize, CSize, CSize]

  def size(queue: Ptr[ByteQueue]): CSize = queue._4 - queue._3

  def append(queue: Ptr[ByteQueue], source: Ptr[Byte], count: CSize): Unit = {
    reserve(queue, count)
    string.memcpy(queue._1 + queue._4, source, count)
    queue._4 = queue._4 + count
  }

  /**
   * Moves up to `count` bytes to `target`.
   *
   * @return
   *   the number of bytes moved
   */
  def take(queue: Ptr[ByteQueue], target: Ptr[Byte], count: CSize): CSize = {
    val taken = if (count < size(queue)) count else size(queue)
    if (taken > 0.toUSize) {
      string.memcpy(target, queue._1 + queue._3, taken)
      queue._3 = queue._3 + taken
    }
    taken
  }

  /** Frees the memory of the queue, not the struct. */
  def free(queue: Ptr[ByteQueue]): Unit = {
    stdlib.free(queue._1)
    queue._1 = null
  }

  /** Makes room for `count` more bytes, moving the content to the start. */
  private def reserve(queue: Ptr[ByteQueue], count: CSize): Unit = {
    val used = size(queue)
    if (queue._3 > 0.toUSize) {
      string.memmove(queue._1, queue._1 + queue._3, used)
      queue._3 = 0.toUSize
      queue._4 = used
    }
    if (used + count > queue._2) {
      val capacity = (used + count) * 2.toUSize
      val memory   = stdlib.realloc(queue._1, capacity)
      if (memory == null) {
        throw new OutOfMemoryError("TLS buffer")
      }
      queue._1 = memory.asInstanceOf[Ptr[Byte]]
      queue._2 = capacity
    }
  }
}
