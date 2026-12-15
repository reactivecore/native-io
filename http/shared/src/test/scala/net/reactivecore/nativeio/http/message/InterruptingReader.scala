package net.reactivecore.nativeio.http.message

import java.net.SocketTimeoutException
import scala.annotation.tailrec

import net.reactivecore.nativeio.ByteReader

/**
 * Interrupts every other read of `source`, starting with the first; a repeated read goes through.
 *
 * @param interrupt
 *   creates the exception of an interrupted read
 */
final class InterruptingReader(source: ByteReader, interrupt: () => Exception = () => new InterruptedException())
    extends ByteReader {
  private var interruptsNext = true

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (interruptsNext) {
      interruptsNext = false
      throw interrupt()
    }
    interruptsNext = true
    source.read(buffer, offset, length)
  }
}

object InterruptingReader {

  /** Repeats `body` until it is neither interrupted nor timed out. */
  @tailrec
  def retry[A](body: => A): A = {
    val result =
      try {
        Some(body)
      } catch {
        case _: InterruptedException | _: SocketTimeoutException => None
      }
    result match {
      case Some(value) => value
      case None        => retry(body)
    }
  }
}
