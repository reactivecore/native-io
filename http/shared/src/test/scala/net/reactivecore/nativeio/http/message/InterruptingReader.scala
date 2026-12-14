package net.reactivecore.nativeio.http.message

import scala.annotation.tailrec

import net.reactivecore.nativeio.ByteReader

/** Interrupts every other read of `source`, starting with the first; a repeated read goes through. */
final class InterruptingReader(source: ByteReader) extends ByteReader {
  private var interruptsNext = true

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (interruptsNext) {
      interruptsNext = false
      throw new InterruptedException()
    }
    interruptsNext = true
    source.read(buffer, offset, length)
  }
}

object InterruptingReader {

  /** Repeats `body` until it is not interrupted. */
  @tailrec
  def retry[A](body: => A): A = {
    val result =
      try {
        Some(body)
      } catch {
        case _: InterruptedException => None
      }
    result match {
      case Some(value) => value
      case None        => retry(body)
    }
  }
}
