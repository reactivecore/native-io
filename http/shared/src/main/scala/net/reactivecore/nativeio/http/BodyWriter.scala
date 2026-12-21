package net.reactivecore.nativeio.http

import sttp.model.Header

import net.reactivecore.nativeio.ByteWriter

/**
 * Sends the body of one message.
 *
 * Bytes may be held back until `flush` or `finish`. `write` throws `IllegalArgumentException` for more bytes than the
 * `Content-Length` of the message, and `IllegalStateException` after `finish`. After a failed write, every further
 * write fails; the response of a request can still be read.
 */
trait BodyWriter extends ByteWriter {

  /** Sends everything written so far, including the head of the message. */
  def flush(): Unit

  /**
   * Completes the message; without it, the peer takes the message as incomplete. Does nothing when called again.
   *
   * @param trailers
   *   headers after the body; sent with chunked bodies only
   * @throws IllegalStateException
   *   when fewer bytes than the `Content-Length` of the message were written
   * @throws IllegalArgumentException
   *   when `trailers` are invalid
   */
  def finish(trailers: Seq[Header] = Nil): Unit
}
