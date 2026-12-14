package net.reactivecore.nativeio.tls.openssl

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.{TlsException, TlsVerification}
import net.reactivecore.nativeio.tls.{ServerName, TlsEngine}
import net.reactivecore.nativeio.tls.openssl.OpenSsl._
import net.reactivecore.nativeio.tls.openssl.OpenSslConstants._

/** A TLS engine on OpenSSL, which reads from `input` and writes to `output`, both in memory. */
private[tls] final class OpenSslEngine private (ssl: SSL, input: BIO, output: BIO) extends TlsEngine {

  def handshake(): Boolean = {
    ERR_clear_error()
    val result = SSL_do_handshake(ssl)
    if (result == 1) {
      true
    } else if (SSL_get_error(ssl, result) == SSL_ERROR_WANT_READ) {
      false
    } else {
      throw handshakeFailure()
    }
  }

  def receive(buffer: Array[Byte], length: Int): Unit = {
    if (length > 0) {
      OpenSslErrors.check(BIO_write(input, buffer.at(0), length), "BIO_write")
    }
  }

  def decrypt(buffer: Array[Byte], offset: Int, length: Int): Int = {
    ERR_clear_error()
    val waiting = BIO_ctrl_pending(output)
    val result  = SSL_read(ssl, buffer.at(offset), length)
    if (result > 0) {
      result
    } else {
      SSL_get_error(ssl, result) match {
        case SSL_ERROR_ZERO_RETURN => -1
        case SSL_ERROR_WANT_READ   =>
          if (SSL_version(ssl) == TLS1_2_VERSION && BIO_ctrl_pending(output) != waiting) {
            throw TlsEngine.renegotiationRefused()
          }
          0
        case _                     => throw OpenSslErrors.exception("Reading from the TLS connection")
      }
    }
  }

  def encrypt(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    if (length > 0) {
      ERR_clear_error()
      OpenSslErrors.check(SSL_write(ssl, buffer.at(offset), length), "Writing to the TLS connection")
    }
  }

  def closeOutput(): Unit = {
    ERR_clear_error()
    if (SSL_shutdown(ssl) < 0) {
      throw OpenSslErrors.exception("Closing the TLS connection")
    }
  }

  def takeOutput(): Array[Byte] = {
    val bytes = new Array[Byte](BIO_ctrl_pending(output).toInt)
    if (bytes.nonEmpty) {
      OpenSslErrors.check(BIO_read(output, bytes.at(0), bytes.length), "BIO_read")
    }
    bytes
  }

  /** Frees the connection, which owns `input` and `output`. */
  def release(): Unit = SSL_free(ssl)

  private def handshakeFailure(): TlsException = {
    val verification = SSL_get_verify_result(ssl)
    if (SSL_get_verify_mode(ssl) != SSL_VERIFY_NONE && verification != 0.toSize) {
      new TlsException(s"Certificate rejected: ${fromCString(X509_verify_cert_error_string(verification))}")
    } else {
      OpenSslErrors.exception("The TLS handshake")
    }
  }
}

private[tls] object OpenSslEngine {

  def client(serverName: ServerName, verification: TlsVerification): OpenSslEngine = {
    val ssl = OpenSslContexts.use(verification) { context =>
      OpenSslErrors.notNull(SSL_new(context), "SSL_new")
    }
    try {
      setServerName(ssl, serverName)
      SSL_set_connect_state(ssl)
      val input  = OpenSslErrors.notNull(BIO_new(BIO_s_mem()), "BIO_new")
      val output = BIO_new(BIO_s_mem())
      if (output == null) {
        BIO_free(input)
      }
      OpenSslErrors.notNull(output, "BIO_new")
      SSL_set_bio(ssl, input, output)
      new OpenSslEngine(ssl, input, output)
    } catch {
      case e: Throwable =>
        SSL_free(ssl)
        throw e
    }
  }

  /** Sets the name to send to the server and to check its certificate for. */
  private def setServerName(ssl: SSL, serverName: ServerName): Unit = Zone {
    val name      = toCString(serverName.name)
    val parameter = SSL_get0_param(ssl)
    if (serverName.isIpAddress) {
      OpenSslErrors.check(X509_VERIFY_PARAM_set1_ip_asc(parameter, name), "Setting the server address")
    } else {
      X509_VERIFY_PARAM_set_hostflags(parameter, X509_CHECK_FLAG_NO_PARTIAL_WILDCARDS.toUInt)
      OpenSslErrors.check(X509_VERIFY_PARAM_set1_host(parameter, name, 0.toUSize), "Setting the server name")
      val result = SSL_ctrl(ssl, SSL_CTRL_SET_TLSEXT_HOSTNAME, TLSEXT_NAMETYPE_host_name.toSize, name)
      OpenSslErrors.check(result.toInt, "Setting the server name")
    }
  }
}
