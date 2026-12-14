package net.reactivecore.nativeio

import net.reactivecore.nativeio.tls.{ServerName, TlsConnection, TlsEngines}

/** Secures connections with TLS 1.2 or 1.3; macOS Native supports TLS 1.2 only. */
object Tls {

  /**
   * Starts TLS as the client over `connection`; blocks until the handshake is done.
   *
   * `serverName` is the host name or IP address the server's certificate must be issued for; a host name is also sent
   * to the server (SNI). The returned connection owns `connection`: closing it closes both, without telling the peer;
   * `shutdownOutput` tells it. Reading after `shutdownOutput` is guaranteed with TLS 1.3 only; with TLS 1.2 it may
   * throw a `TlsException`.
   *
   * Reading throws a `TlsException` when the peer ends the stream without announcing it or asks for a renegotiation. A
   * write that fails or is interrupted makes later writes fail.
   *
   * Throws `TlsException` when the handshake fails or the certificate is rejected, the `IOException` of `connection`
   * when that fails, and `InterruptedException` when the thread is interrupted; `connection` is closed then.
   */
  def client(
      connection: Connection,
      serverName: String,
      options: TlsClientOptions = TlsClientOptions()
  ): Connection = {
    try {
      val engine = TlsEngines.client(ServerName.parse(serverName), options.verification)
      val tls    = new TlsConnection(connection, engine)
      try {
        tls.handshake()
        tls
      } catch {
        case e: Throwable =>
          tls.close()
          throw e
      }
    } catch {
      case e: Throwable =>
        connection.close()
        throw e
    }
  }
}

/** Configures the client side of a TLS connection. */
case class TlsClientOptions(verification: TlsVerification = TlsVerification.System)

/** Decides which server certificates are accepted. */
enum TlsVerification {

  /** Accepts certificates issued for the server name by an authority the system trusts; the JVM has its own list. */
  case System

  /** Accepts certificates issued for the server name by one of the given authorities only, in PEM format. */
  case TrustedCertificates(pem: String)

  /**
   * Accepts every certificate.
   *
   * '''INSECURE''': anyone on the network path can impersonate the server, and read and change all data. Never use this
   * in production.
   */
  case InsecureAcceptAll
}
