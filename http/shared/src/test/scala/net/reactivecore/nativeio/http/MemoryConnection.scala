package net.reactivecore.nativeio.http

import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets.ISO_8859_1
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.Connection

/** Delivers one of `pieces` per read, then the end of the stream, and records what is written. */
final class MemoryConnection(pieces: String*) extends Connection {
  private var remaining = pieces.filter(_.nonEmpty).map(_.getBytes(ISO_8859_1)).toList
  private val output    = new ByteArrayOutputStream()

  private var timesOutRead    = false
  private var interruptsWrite = false
  private var closed          = false

  var readDeadline: Option[Deadline]  = None
  var writeDeadline: Option[Deadline] = None

  /** Everything written so far. */
  def written: String = new String(output.toByteArray, ISO_8859_1)

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (timesOutRead) {
      timesOutRead = false
      throw new SocketTimeoutException()
    }
    remaining match {
      case Nil           => -1
      case piece :: rest =>
        val count = math.min(length, piece.length)
        System.arraycopy(piece, 0, buffer, offset, count)
        remaining = if (count == piece.length) rest else piece.drop(count) :: rest
        count
    }
  }

  /** Whether the connection is closed; the pieces count as answers that arrive only after a write. */
  def isReadable: Boolean = closed

  /** Lets the next read fail with a `SocketTimeoutException`. */
  def timeOutNextRead(): Unit = timesOutRead = true

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    if (interruptsWrite) {
      interruptsWrite = false
      throw new InterruptedException()
    }
    output.write(buffer, offset, length)
  }

  /** Lets the next write fail with an `InterruptedException`. */
  def interruptNextWrite(): Unit = interruptsWrite = true

  def shutdownOutput(): Unit = ()

  def close(): Unit = closed = true

  def isClosed: Boolean = closed
}

object MemoryConnection {

  /** Runs `body` with `text` delivered byte by byte and cut in two at every position. */
  def cutEverywhere(text: String)(body: MemoryConnection => Unit): Unit = {
    body(new MemoryConnection(text.map(_.toString)*))
    (0 to text.length).foreach { position =>
      body(new MemoryConnection(text.take(position), text.drop(position)))
    }
  }
}
