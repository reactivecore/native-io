package net.reactivecore.nativeio

import net.reactivecore.nativeio.tls.{ServerName, TlsConnection, TlsEngines}

/** Secures connections with TLS 1.2 or 1.3; macOS Native supports TLS 1.2 only. */
object Tls {

  /**
   * Starts TLS as the client over a connection; blocks until the handshake is done.
   *
   * Closing the returned connection closes both, without telling the peer; `shutdownOutput` tells it. Reading after
   * `shutdownOutput` is guaranteed with TLS 1.3 only; with TLS 1.2 it may throw a [[TlsException]].
   *
   * Reading throws a [[TlsException]] when the peer ends the stream without announcing it or asks for a renegotiation.
   * A write that fails, is interrupted or runs into its deadline makes later writes fail.
   *
   * The deadlines of `connection` also limit the handshake. The returned connection has the same ones: setting a
   * deadline on one sets it on the other, and may also affect a call that is already running. `shutdownOutput` is
   * limited like a write.
   *
   * @param connection
   *   the connection to secure; owned by the returned one, and closed when this method throws
   * @param serverName
   *   host name or IP address the server's certificate must be issued for; a host name is also sent to the server (SNI)
   * @param options
   *   configures the certificate check
   * @return
   *   the secured connection
   * @throws TlsException
   *   when the handshake fails or the certificate is rejected
   * @throws java.net.SocketTimeoutException
   *   when a deadline of `connection` has passed
   * @throws java.io.IOException
   *   when `connection` fails
   * @throws InterruptedException
   *   when the thread is interrupted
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

/**
 * Configures the client side of a TLS connection.
 *
 * @param verification
 *   decides which server certificates are accepted
 */
final case class TlsClientOptions(verification: TlsVerification = TlsVerification.System)

/** Decides which server certificates are accepted. */
enum TlsVerification {

  /** Accepts certificates issued for the server name by an authority the system trusts; the JVM has its own list. */
  case System

  /**
   * Accepts certificates issued for the server name by one of the given authorities only.
   *
   * @param pem
   *   the certificates of the authorities, in PEM format
   */
  case TrustedCertificates(pem: String)

  /**
   * Accepts every certificate.
   *
   * '''INSECURE''': anyone on the network path can impersonate the server, and read and change all data. Never use this
   * in production.
   */
  case InsecureAcceptAll
}
