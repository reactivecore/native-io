package net.reactivecore.nativeio.tls

import net.reactivecore.nativeio.TlsException

/**
 * Encrypts and decrypts one TLS connection in memory, without I/O; not thread-safe.
 *
 * Every operation throws `TlsException` when the connection is broken; `takeOutput` then returns the alert for the
 * peer, if any. No operation may follow `release`.
 */
private[nativeio] trait TlsEngine {

  /** Advances the handshake as far as the received bytes allow; returns whether it is done. */
  def handshake(): Boolean

  /** Adds the first `length` encrypted bytes of `buffer`, received from the peer. */
  def receive(buffer: Array[Byte], length: Int): Unit

  /**
   * Decrypts received bytes into `buffer`.
   *
   * @return
   *   the number of decrypted bytes, `0` when more received bytes are needed, `-1` at the peer's goodbye
   */
  def decrypt(buffer: Array[Byte], offset: Int, length: Int): Int

  /** Encrypts `length` bytes of `buffer` into the output. */
  def encrypt(buffer: Array[Byte], offset: Int, length: Int): Unit

  /** Adds the goodbye to the output. */
  def closeOutput(): Unit

  /** Removes and returns the encrypted bytes to send to the peer. */
  def takeOutput(): Array[Byte]

  /** Frees the resources of the engine. */
  def release(): Unit
}

private[nativeio] object TlsEngine {

  /** Most bytes of plain text in one TLS record. */
  val MaxRecordSize: Int = 16 * 1024

  /** Returns the failure for a peer that starts a new handshake on an established TLS 1.2 connection. */
  def renegotiationRefused(): TlsException = new TlsException(
    "The peer asked for a TLS renegotiation, which is refused"
  )
}
