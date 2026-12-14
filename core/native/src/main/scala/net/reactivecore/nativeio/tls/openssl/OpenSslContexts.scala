package net.reactivecore.nativeio.tls.openssl

import scala.annotation.tailrec
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.{TlsException, TlsVerification}
import net.reactivecore.nativeio.tls.openssl.OpenSsl._
import net.reactivecore.nativeio.tls.openssl.OpenSslConstants._

/** Configures OpenSSL for outgoing connections. */
private[openssl] object OpenSslContexts {

  /** TLS 1.2 cipher suites with forward secrecy and authenticated encryption. */
  private def Tls12Ciphers: CString = c"ECDHE+AESGCM:ECDHE+CHACHA20"

  private lazy val systemContext: SSL_CTX = {
    create(SSL_VERIFY_PEER) { context =>
      OpenSslErrors.check(SSL_CTX_set_default_verify_paths(context), "Loading the trusted certificates of the system")
    }
  }

  private lazy val insecureContext: SSL_CTX = create(SSL_VERIFY_NONE)(_ => ())

  /** Runs `body` with a context for `verification`, valid during the call. */
  def use[A](verification: TlsVerification)(body: SSL_CTX => A): A = {
    verification match {
      case TlsVerification.System                   => body(systemContext)
      case TlsVerification.InsecureAcceptAll        => body(insecureContext)
      case TlsVerification.TrustedCertificates(pem) =>
        val context = create(SSL_VERIFY_PEER)(trust(_, pem))
        try {
          body(context)
        } finally {
          SSL_CTX_free(context)
        }
    }
  }

  private def create(verifyMode: Int)(configure: SSL_CTX => Unit): SSL_CTX = {
    ERR_clear_error()
    val context = OpenSslErrors.notNull(SSL_CTX_new(TLS_client_method()), "SSL_CTX_new")
    try {
      val minimum = SSL_CTX_ctrl(context, SSL_CTRL_SET_MIN_PROTO_VERSION, TLS1_2_VERSION.toSize, null)
      OpenSslErrors.check(minimum.toInt, "Setting the minimum TLS version")
      OpenSslErrors.check(SSL_CTX_set_cipher_list(context, Tls12Ciphers), "Setting the cipher suites")
      SSL_CTX_set_options(context, SSL_OP_NO_RENEGOTIATION.toULong)
      SSL_CTX_set_verify(context, verifyMode, null)
      configure(context)
      context
    } catch {
      case e: Throwable =>
        SSL_CTX_free(context)
        throw e
    }
  }

  /** Adds the certificates of `pem` to the trusted ones. */
  private def trust(context: SSL_CTX, pem: String): Unit = {
    val bytes = pem.getBytes("US-ASCII")
    if (bytes.isEmpty) {
      throw new TlsException("No trusted certificates given")
    }
    val store = SSL_CTX_get_cert_store(context)
    OpenSslErrors.check(X509_STORE_set_flags(store, X509_V_FLAG_PARTIAL_CHAIN), "Trusting certificates of any level")
    val bio   = OpenSslErrors.notNull(BIO_new_mem_buf(bytes.at(0), bytes.length), "BIO_new_mem_buf")

    @tailrec
    def addAll(count: Int): Int = {
      val certificate = PEM_read_bio_X509(bio, null, null, null)
      if (certificate == null) {
        if (ERR_get_error() != PEM_NO_START_LINE) {
          throw new TlsException("Invalid trusted certificates")
        }
        count
      } else {
        val result = X509_STORE_add_cert(store, certificate)
        X509_free(certificate)
        OpenSslErrors.check(result, "Adding a trusted certificate")
        addAll(count + 1)
      }
    }

    try {
      if (addAll(0) == 0) {
        throw new TlsException("No trusted certificates given")
      }
    } finally {
      BIO_free(bio)
      ERR_clear_error()
    }
  }
}
