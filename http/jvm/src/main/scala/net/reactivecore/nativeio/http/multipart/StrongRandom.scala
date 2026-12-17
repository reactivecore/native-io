package net.reactivecore.nativeio.http.multipart

import java.security.SecureRandom

/** Bytes from a cryptographically strong random generator. */
private[multipart] object StrongRandom {
  private val random = new SecureRandom()

  /** Returns `count` random bytes. */
  def bytes(count: Int): Array[Byte] = {
    val result = new Array[Byte](count)
    random.nextBytes(result)
    result
  }
}
