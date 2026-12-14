package net.reactivecore.nativeio.tls.apple

import scala.annotation.tailrec
import scala.scalanative.libc.stdlib
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.{TlsException, TlsVerification}
import net.reactivecore.nativeio.tls.{ServerName, TlsEngine}
import net.reactivecore.nativeio.tls.apple.ByteQueue.ByteQueue
import net.reactivecore.nativeio.tls.apple.CoreFoundation.{check, exception}
import net.reactivecore.nativeio.tls.apple.SecurityFramework._

/** A TLS 1.2 engine on Secure Transport, which moves encrypted bytes through `buffers`. */
private[tls] final class SecureTransportEngine private (
    context: SSLContextRef,
    buffers: Ptr[SecureTransportEngine.Buffers],
    trust: ServerTrust
) extends TlsEngine {
  // Whether the output was closed before the goodbye of the peer arrived
  private var closedFirst = false

  @tailrec
  def handshake(): Boolean = {
    SSLHandshake(context) match {
      case `errSecSuccess`           => true
      case `errSSLWouldBlock`        => false
      case `errSSLPeerAuthCompleted` =>
        trust.check(context)
        handshake()
      case status                    => throw exception(status, "The TLS handshake")
    }
  }

  def receive(buffer: Array[Byte], length: Int): Unit = {
    if (length > 0) {
      ByteQueue.append(buffers.at1, buffer.at(0), length.toUSize)
    }
  }

  def decrypt(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (closedFirst) {
      throw new TlsException("Secure Transport cannot read after the output was shut down")
    }
    val waiting = ByteQueue.size(buffers.at2)
    val count   = stackalloc[CSize]()
    !count = 0.toUSize
    val status  = SSLRead(context, buffer.at(offset), length.toUSize, count)
    if (!count == 0.toUSize && status == errSSLClosedGraceful) {
      -1
    } else if (!count == 0.toUSize && status != errSecSuccess && status != errSSLWouldBlock) {
      throw exception(status, "Reading from the TLS connection")
    } else if (ByteQueue.size(buffers.at2) != waiting && sessionState != kSSLClosed) {
      throw TlsEngine.renegotiationRefused()
    } else {
      (!count).toInt
    }
  }

  private def sessionState: CInt = {
    val state = stackalloc[CInt]()
    check(SSLGetSessionState(context, state), "SSLGetSessionState")
    !state
  }

  def encrypt(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    if (length > 0) {
      val count = stackalloc[CSize]()
      check(SSLWrite(context, buffer.at(offset), length.toUSize, count), "Writing to the TLS connection")
    }
  }

  def closeOutput(): Unit = {
    closedFirst = sessionState != kSSLClosed
    check(SSLClose(context), "Closing the TLS connection")
  }

  def takeOutput(): Array[Byte] = {
    val bytes = new Array[Byte](ByteQueue.size(buffers.at2).toInt)
    if (bytes.nonEmpty) {
      ByteQueue.take(buffers.at2, bytes.at(0), bytes.length.toUSize)
    }
    bytes
  }

  def release(): Unit = {
    CFRelease(context)
    SecureTransportEngine.free(buffers)
  }
}

private[tls] object SecureTransportEngine {

  /** Encrypted bytes received from the peer, and those to send. */
  private type Buffers = CStruct2[ByteQueue, ByteQueue]

  /** ECDHE suites with AES-GCM or ChaCha20, by their IANA numbers. */
  private val Ciphers = Array(0xc02c, 0xc02b, 0xcca9, 0xc030, 0xc02f, 0xcca8)

  /** Takes received bytes for Secure Transport. */
  private val read: SSLTransfer = CFuncPtr3.fromScalaFunction { (connection, data, count) =>
    val wanted = !count
    !count = ByteQueue.take(connection.asInstanceOf[Ptr[Buffers]].at1, data, wanted)
    if (!count < wanted) errSSLWouldBlock else errSecSuccess
  }

  /** Stores bytes of Secure Transport to send. */
  private val write: SSLTransfer = CFuncPtr3.fromScalaFunction { (connection, data, count) =>
    ByteQueue.append(connection.asInstanceOf[Ptr[Buffers]].at2, data, !count)
    errSecSuccess
  }

  def client(serverName: ServerName, verification: TlsVerification): SecureTransportEngine = {
    val trust   = new ServerTrust(serverName, verification)
    val context = SSLCreateContext(null, kSSLClientSide, kSSLStreamType)
    if (context == null) {
      throw new TlsException("SSLCreateContext failed")
    }
    val buffers = stdlib.calloc(1.toUSize, sizeof[Buffers]).asInstanceOf[Ptr[Buffers]]
    try {
      if (buffers == null) {
        throw new OutOfMemoryError("TLS buffers")
      }
      configure(context, buffers, serverName)
      new SecureTransportEngine(context, buffers, trust)
    } catch {
      case e: Throwable =>
        CFRelease(context)
        free(buffers)
        throw e
    }
  }

  private def configure(context: SSLContextRef, buffers: Ptr[Buffers], serverName: ServerName): Unit = {
    check(SSLSetIOFuncs(context, read, write), "SSLSetIOFuncs")
    check(SSLSetConnection(context, buffers.asInstanceOf[Ptr[Byte]]), "SSLSetConnection")
    check(SSLSetProtocolVersionMin(context, kTLSProtocol12), "Setting the minimum TLS version")
    check(SSLSetSessionOption(context, kSSLSessionOptionBreakOnServerAuth, true), "SSLSetSessionOption")
    val ciphers = stackalloc[CUnsignedShort](Ciphers.length)
    Ciphers.indices.foreach(i => ciphers(i) = Ciphers(i).toUShort)
    check(SSLSetEnabledCiphers(context, ciphers, Ciphers.length.toUSize), "Setting the cipher suites")
    if (!serverName.isIpAddress) {
      val name = serverName.name.getBytes("UTF-8")
      check(SSLSetPeerDomainName(context, name.at(0), name.length.toUSize), "Setting the server name")
    }
  }

  private def free(buffers: Ptr[Buffers]): Unit = {
    if (buffers != null) {
      ByteQueue.free(buffers.at1)
      ByteQueue.free(buffers.at2)
      stdlib.free(buffers)
    }
  }
}
