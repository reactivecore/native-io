package net.reactivecore.nativeio.http.message

import java.io.IOException
import java.net.SocketTimeoutException

import net.reactivecore.nativeio.ByteReader

/**
 * The body of a request on the server side.
 *
 * @param expectsContinue
 *   whether the client waits for `100 Continue` before it sends the body
 * @param sendContinue
 *   sends `100 Continue`; runs at most once, before the first read or a streamed response
 */
private[http] final class RequestBody(body: BodyReader, expectsContinue: Boolean, sendContinue: () => Unit)
    extends ByteReader {
  // Whether the client still waits for `100 Continue`
  private var waiting = expectsContinue && !body.isFinished

  // Whether the response was started while the client was waiting; the body is never sent then
  private var abandoned = false

  private var failed = false

  def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (abandoned) {
      throw new IllegalStateException("The response was started without asking the client for the body")
    }
    try {
      if (length > 0) {
        continueIfWaiting()
      }
      body.read(buffer, offset, length)
    } catch {
      case e: SocketTimeoutException =>
        throw e
      case e: IOException            =>
        failed = true
        throw e
    }
  }

  /** Whether the body was read to its end. */
  def isFinished: Boolean = body.isFinished

  /** Whether the end of the body can still be reached without asking the client for it. */
  def isReadable: Boolean = !waiting && !failed

  /** Refuses further reads if the client still waits for `100 Continue`. */
  def abandonIfWaiting(): Unit = abandoned = waiting

  /** Sends `100 Continue` if the client still waits for it. */
  def continueIfWaiting(): Unit = {
    if (waiting) {
      waiting = false
      sendContinue()
    }
  }

  /**
   * Reads up to `limit` remaining bytes; returns whether the body ended within them.
   *
   * @throws java.net.SocketTimeoutException
   *   when a read times out; can be called again then
   */
  def drain(limit: Int): Boolean = {
    val buffer    = new Array[Byte](RequestBody.DrainBufferSize)
    var remaining = limit.toLong
    try {
      while (isReadable && !body.isFinished && remaining >= 0) {
        remaining -= math.max(read(buffer, 0, math.min(buffer.length.toLong, remaining + 1).toInt), 0)
      }
      isReadable && remaining >= 0
    } catch {
      case e: SocketTimeoutException => throw e
      case _: IOException            => false
    }
  }
}

private[http] object RequestBody {

  /** Size of the buffer for skipped bytes. */
  private val DrainBufferSize = 8 * 1024
}
