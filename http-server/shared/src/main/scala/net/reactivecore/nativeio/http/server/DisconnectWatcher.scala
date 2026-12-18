package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.util.concurrent.CountDownLatch

import ox.never

import net.reactivecore.nativeio.{ByteReader, Connection}
import net.reactivecore.nativeio.http.HttpServerConnection

/**
 * Notices when the client of a request disconnects, by reading from the connection once the request body is read.
 *
 * A byte of the next request stops the watching and stays in the buffer of `http`.
 */
private[server] final class DisconnectWatcher(connection: Connection, http: HttpServerConnection) {
  private val bodyRead = new CountDownLatch(if (http.isBodyRead) 0 else 1)

  // Guards `reading` and `stopped`, and signals the end of reading
  private val lock                   = new Object
  private var reading: Thread | Null = null
  private var stopped                = false

  /** Returns the request body, which lets the watching start at its end. */
  def watched(body: ByteReader): ByteReader = (buffer: Array[Byte], offset: Int, length: Int) => {
    val count = body.read(buffer, offset, length)
    if (http.isBodyRead) {
      bodyRead.countDown()
    }
    count
  }

  /**
   * Waits until the client disconnects before the response is finished; ends only by interruption otherwise.
   *
   * @throws ClientDisconnected
   *   when the client ended the connection or its outgoing direction
   * @throws java.io.IOException
   *   when the connection fails
   */
  def watch(): Nothing = {
    bodyRead.await()
    if (startReading()) {
      connection.readDeadline = None
      val requestFollows =
        try {
          http.awaitRequest()
        } catch {
          case _: InterruptedException if isStopped => true
          case _: IOException if isAnswered         => true
        } finally {
          endReading()
        }
      if (!requestFollows && !isAnswered) {
        throw new ClientDisconnected()
      }
    }
    never
  }

  /** Ends the watching, and waits until it no longer reads from the connection. */
  def stop(): Unit = lock.synchronized {
    stopped = true
    Option(reading).foreach(_.interrupt())
    while (reading != null) {
      lock.wait()
    }
  }

  /** Marks the current thread as reading; returns `false` once stopped. */
  private def startReading(): Boolean = lock.synchronized {
    if (!stopped) {
      reading = Thread.currentThread()
    }
    !stopped
  }

  /** Ends reading; drops an interrupt of `stop` that arrived after the read. */
  private def endReading(): Unit = lock.synchronized {
    reading = null
    if (stopped) {
      Thread.interrupted()
    }
    lock.notifyAll()
  }

  private def isStopped: Boolean = lock.synchronized(stopped)

  private def isAnswered: Boolean = http.state == HttpServerConnection.State.AwaitingRequest
}

/** The client ended the connection before the response was complete. */
private[server] final class ClientDisconnected extends IOException("The client disconnected")
