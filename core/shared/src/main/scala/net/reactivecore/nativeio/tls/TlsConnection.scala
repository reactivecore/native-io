package net.reactivecore.nativeio.tls

import java.io.IOException
import java.nio.channels.ClosedChannelException
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock
import scala.annotation.tailrec
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.{Connection, Deadlines, ReadAhead, TlsException}

/**
 * Runs a TLS engine over `connection`.
 *
 * The engine's monitor is held for work in memory only. `writeLock` keeps encrypted bytes in order while they are sent;
 * bytes a read produces wait for the next write.
 */
private[nativeio] final class TlsConnection(connection: Connection, engine: TlsEngine) extends Connection {
  private val readLock  = new ReentrantLock()
  private val writeLock = new ReentrantLock()
  private val received  = new Array[Byte](TlsConnection.ReceiveBufferSize)

  // Guarded by the engine's monitor
  private var released                      = false
  private var failure: Option[TlsException] = None

  // Guarded by readLock
  private val readAhead = new ReadAhead()

  // Guarded by writeLock
  private var output = OutputState.Open

  def readDeadline: Option[Deadline]                    = connection.readDeadline
  def readDeadline_=(deadline: Option[Deadline]): Unit  = connection.readDeadline = deadline
  def writeDeadline: Option[Deadline]                   = connection.writeDeadline
  def writeDeadline_=(deadline: Option[Deadline]): Unit = connection.writeDeadline = deadline

  /** Completes the handshake; runs before any other operation. */
  def handshake(): Unit = {
    val done =
      try {
        send(_.handshake())
      } catch {
        case e: TlsException =>
          sendAlert(e)
          throw e
      }
    if (!done) {
      receive("The connection ended during the TLS handshake")
      handshake()
    }
  }

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    if (length == 0) {
      0
    } else {
      locked(readLock) {
        checkOpen()
        Deadlines.check(readDeadline)
        if (readAhead.isEmpty) {
          decrypt(buffer, offset, length, waits = true)
        } else {
          readAhead.take(buffer, offset)
        }
      }
    }
  }

  def isReadable: Boolean = {
    locked(readLock) {
      try {
        readAhead.fill(decrypt(_, _, _, waits = false))
      } catch {
        case _: IOException => true
      }
    }
  }

  def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    Objects.checkFromIndexSize(offset, length, buffer.length)
    if (length > 0) {
      locked(writeLock) {
        changeOutput(OutputState.Open) {
          (offset until offset + length by TlsEngine.MaxRecordSize).foreach { position =>
            val count = math.min(TlsEngine.MaxRecordSize, offset + length - position)
            send(_.encrypt(buffer, position, count))
          }
        }
      }
    }
  }

  def shutdownOutput(): Unit = {
    locked(writeLock) {
      if (output != OutputState.Closed) {
        changeOutput(OutputState.Closed) {
          send(_.closeOutput())
          connection.shutdownOutput()
        }
      }
    }
  }

  def close(): Unit = {
    try {
      connection.close()
    } finally {
      engine.synchronized {
        if (!released) {
          released = true
          engine.release()
        }
      }
    }
  }

  /**
   * Decrypts into `buffer`, receiving from the peer as needed.
   *
   * @param waits
   *   whether to wait for the peer; without, returns `0` when nothing can be decrypted from what has arrived
   * @return
   *   the number of decrypted bytes, or `-1` at the peer's goodbye
   */
  @tailrec
  private def decrypt(buffer: Array[Byte], offset: Int, length: Int, waits: Boolean): Int = {
    val count = withEngine(_.decrypt(buffer, offset, length))
    if (count != 0 || !(waits || connection.isReadable)) {
      count
    } else {
      receive("The connection ended without a TLS goodbye; data may be missing")
      decrypt(buffer, offset, length, waits)
    }
  }

  /**
   * Passes the next bytes of the peer to the engine.
   *
   * @throws TlsException
   *   with `endMessage` at the end of the stream
   */
  private def receive(endMessage: String): Unit = {
    val count = connection.read(received, 0, received.length)
    if (count < 0) {
      throw new TlsException(endMessage)
    }
    withEngine(_.receive(received, count))
  }

  /** Runs `body`, which sends, and moves the output to `next`; a failure leaves the output broken. */
  private def changeOutput(next: OutputState)(body: => Unit): Unit = {
    checkOpen()
    Deadlines.check(writeDeadline)
    output match {
      case OutputState.Open   => ()
      case OutputState.Closed => throw new ClosedChannelException()
      case OutputState.Broken => throw new TlsException("An earlier write did not complete")
    }
    output = OutputState.Broken
    body
    output = next
  }

  private def checkOpen(): Unit = {
    if (engine.synchronized(released)) {
      throw new ClosedChannelException()
    }
  }

  /** Runs `body` with the engine and sends the output; a reader never sees the output of `body` waiting. */
  private def send[A](body: TlsEngine => A): A = {
    val (result, bytes) = withEngine { engine =>
      (body(engine), engine.takeOutput())
    }
    connection.write(bytes, 0, bytes.length)
    result
  }

  /** Sends the alert of a failed handshake; a failure to do so is suppressed in `cause`. */
  private def sendAlert(cause: TlsException): Unit = {
    try {
      val bytes = engine.synchronized(engine.takeOutput())
      connection.write(bytes, 0, bytes.length)
    } catch {
      case e: IOException => cause.addSuppressed(e)
    }
  }

  /** Runs `body` with the engine; a `TlsException` is final and thrown again by later calls. */
  private def withEngine[A](body: TlsEngine => A): A = engine.synchronized {
    if (released) {
      throw new ClosedChannelException()
    }
    failure.foreach(e => throw new TlsException(e.getMessage, e))
    try {
      body(engine)
    } catch {
      case e: TlsException =>
        failure = Some(e)
        throw e
    }
  }

  private def locked[A](lock: ReentrantLock)(body: => A): A = {
    lock.lockInterruptibly()
    try {
      body
    } finally {
      lock.unlock()
    }
  }
}

private object TlsConnection {

  /** Bytes read from the underlying connection at once; holds one encrypted record. */
  private val ReceiveBufferSize = TlsEngine.MaxRecordSize + 1024
}

/** Whether a TLS connection can send. */
private enum OutputState {
  case Open, Closed, Broken
}
