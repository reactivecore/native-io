package net.reactivecore.nativeio.http.client

import scala.concurrent.duration._

import net.reactivecore.nativeio.{ConnectOptions, TlsClientOptions}
import net.reactivecore.nativeio.http.HttpLimits

/**
 * Configures an [[HttpClient]].
 *
 * @param maxConnectionsPerHost
 *   most open connections for one scheme, host and port, at least 1
 * @param maxConnections
 *   most open connections, at least 1
 * @param idleTimeout
 *   longest time a connection stays unused before it is closed instead of used again
 * @param requestTimeout
 *   longest time of a request, from waiting for a connection to the end of the response body; `None` for no limit
 * @param maxRedirects
 *   most redirects a request follows, `0` for none
 * @param connect
 *   options of new connections; their timeout covers the TLS handshake too, and applies within `requestTimeout`
 * @param tls
 *   options of `https` connections
 * @param limits
 *   limits for received responses
 */
final case class HttpClientOptions(
    maxConnectionsPerHost: Int = HttpClientOptions.DefaultMaxConnectionsPerHost,
    maxConnections: Int = HttpClientOptions.DefaultMaxConnections,
    idleTimeout: FiniteDuration = HttpClientOptions.DefaultIdleTimeout,
    requestTimeout: Option[FiniteDuration] = Some(HttpClientOptions.DefaultRequestTimeout),
    maxRedirects: Int = 0,
    connect: ConnectOptions = ConnectOptions(),
    tls: TlsClientOptions = TlsClientOptions(),
    limits: HttpLimits = HttpLimits()
) {
  require(maxConnectionsPerHost > 0, s"Invalid maxConnectionsPerHost: $maxConnectionsPerHost")
  require(maxConnections > 0, s"Invalid maxConnections: $maxConnections")
  require(idleTimeout > Duration.Zero, s"Invalid idleTimeout: $idleTimeout")
  require(requestTimeout.forall(_ > Duration.Zero), s"Invalid requestTimeout: $requestTimeout")
  require(maxRedirects >= 0, s"Invalid maxRedirects: $maxRedirects")
}

/** Defaults of [[HttpClientOptions]]. */
object HttpClientOptions {

  /** Default most open connections for one scheme, host and port. */
  val DefaultMaxConnectionsPerHost: Int = 16

  /** Default most open connections. */
  val DefaultMaxConnections: Int = 256

  /** Default longest time a connection stays unused. */
  val DefaultIdleTimeout: FiniteDuration = 60.seconds

  /** Default longest time of a request. */
  val DefaultRequestTimeout: FiniteDuration = 60.seconds
}
