package net.reactivecore.nativeio.tls.apple

import scala.scalanative.unsafe._

import net.reactivecore.nativeio.TlsException
import net.reactivecore.nativeio.tls.apple.SecurityFramework._

/** Converts between Scala and Core Foundation values. */
private[apple] object CoreFoundation {

  /** Length that messages of the system are cut to. */
  private val MaxMessageLength = 1024

  /** Runs `body` with a Core Foundation string. */
  def usingString[A](value: String)(body: CFTypeRef => A): A = {
    val string = Zone {
      CFStringCreateWithCString(null, toCString(value), kCFStringEncodingUTF8)
    }
    using(string, "Creating a string")(body)
  }

  /**
   * Runs `body` with `value`, which it releases afterwards.
   *
   * @param operation
   *   names the origin of `value` in the exception
   * @throws TlsException
   *   when `value` is null
   */
  def using[A](value: CFTypeRef, operation: String)(body: CFTypeRef => A): A = {
    if (value == null) {
      throw new TlsException(s"$operation failed")
    }
    try {
      body(value)
    } finally {
      CFRelease(value)
    }
  }

  /**
   * Checks the status of a call.
   *
   * @throws TlsException
   *   when `status` is an error
   */
  def check(status: OSStatus, operation: String): Unit = {
    if (status != errSecSuccess) {
      throw exception(status, operation)
    }
  }

  /** Returns an exception with the system's message for `status`. */
  def exception(status: OSStatus, operation: String): TlsException = {
    new TlsException(s"$operation failed: ${takeString(SecCopyErrorMessageString(status, null))} ($status)")
  }

  /** Returns the text of a Core Foundation string and releases it. */
  def takeString(string: CFTypeRef): String = {
    if (string == null) {
      "unknown error"
    } else {
      val buffer = stackalloc[Byte](MaxMessageLength)
      val fits   = CFStringGetCString(string, buffer, MaxMessageLength.toSize, kCFStringEncodingUTF8)
      CFRelease(string)
      if (fits) fromCString(buffer) else "unknown error"
    }
  }
}
