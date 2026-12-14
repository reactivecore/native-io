package net.reactivecore.nativeio

import java.io.IOException

/** Signals a failed handshake, a rejected certificate or a broken TLS stream. */
class TlsException(message: String, cause: Throwable = null) extends IOException(message, cause)
