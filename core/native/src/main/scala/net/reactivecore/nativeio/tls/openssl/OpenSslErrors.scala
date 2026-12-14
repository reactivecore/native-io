package net.reactivecore.nativeio.tls.openssl

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.TlsException
import net.reactivecore.nativeio.tls.openssl.OpenSsl._

/** Turns failed OpenSSL calls into exceptions. */
private[openssl] object OpenSslErrors {

  /** Length that OpenSSL's error messages are cut to. */
  private val MaxMessageLength = 256

  /**
   * Checks the result of a call.
   *
   * @throws TlsException
   *   with the pending error when `result` is not positive
   */
  def check(result: Int, operation: String): Unit = {
    if (result <= 0) {
      throw exception(operation)
    }
  }

  /**
   * Returns `pointer` unless it is null.
   *
   * @throws TlsException
   *   with the pending error when `pointer` is null
   */
  def notNull(pointer: Ptr[Byte], operation: String): Ptr[Byte] = {
    if (pointer == null) throw exception(operation) else pointer
  }

  /** Returns an exception with the pending error. */
  def exception(operation: String): TlsException = {
    val code = ERR_get_error()
    if (code == 0.toUSize) {
      new TlsException(s"$operation failed")
    } else {
      val buffer = stackalloc[Byte](MaxMessageLength)
      ERR_error_string_n(code, buffer, MaxMessageLength.toUSize)
      new TlsException(s"$operation failed: ${fromCString(buffer)}")
    }
  }
}
