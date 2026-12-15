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
    connection.readDeadline = None
    val requestFollows =
      try {
        http.awaitRequest()
      } catch {
        case _: IOException if isAnswered => true
      }
    if (!requestFollows && !isAnswered) {
      throw new ClientDisconnected()
    }
    never
  }

  private def isAnswered: Boolean = http.state == HttpServerConnection.State.AwaitingRequest
}

/** The client ended the connection before the response was complete. */
private[server] final class ClientDisconnected extends IOException("The client disconnected")
