package net.reactivecore.nativeio.http.server

import scala.concurrent.duration._

import net.reactivecore.nativeio.ListenOptions
import net.reactivecore.nativeio.http.HttpLimits

/**
 * Configures an [[HttpServer]].
 *
 * @param host
 *   host name or IP address to listen on; `0.0.0.0` listens on all IPv4 addresses, `::` also on IPv6
 * @param port
 *   TCP port to listen on; `0` picks a free one
 * @param maxConnections
 *   most connections served at once; further ones are closed right after they are accepted
 * @param idleTimeout
 *   longest wait for the next request of a connection
 * @param headTimeout
 *   longest time from the first byte of a request until its head is read
 * @param bodyTimeout
 *   longest time to read a request body, from the end of its head; `None` for no limit
 * @param responseTimeout
 *   longest time to write a response, from the end of the request head; `None` for no limit
 * @param shutdownTimeout
 *   time that running requests get to finish when the server stops gracefully
 * @param limits
 *   limits of received requests
 * @param listen
 *   options of the listener and the accepted connections
 * @param events
 *   receives what happens in the server
 */
case class HttpServerOptions(
    host: String = "0.0.0.0",
    port: Int = HttpServerOptions.DefaultPort,
    maxConnections: Int = HttpServerOptions.DefaultMaxConnections,
    idleTimeout: FiniteDuration = HttpServerOptions.DefaultIdleTimeout,
    headTimeout: FiniteDuration = HttpServerOptions.DefaultHeadTimeout,
    bodyTimeout: Option[FiniteDuration] = None,
    responseTimeout: Option[FiniteDuration] = None,
    shutdownTimeout: FiniteDuration = HttpServerOptions.DefaultShutdownTimeout,
    limits: HttpLimits = HttpLimits(),
    listen: ListenOptions = ListenOptions(),
    events: HttpServerEvents = HttpServerEvents
) {
  require(maxConnections > 0, s"Most connections must be positive: $maxConnections")
}

object HttpServerOptions {

  /** Default TCP port. */
  val DefaultPort: Int = 8080

  /** Default number of connections served at once. */
  val DefaultMaxConnections: Int = 10000

  /** Default longest wait for the next request of a connection. */
  val DefaultIdleTimeout: FiniteDuration = 60.seconds

  /** Default longest time to read a request head. */
  val DefaultHeadTimeout: FiniteDuration = 30.seconds

  /** Default time that running requests get to finish when the server stops gracefully. */
  val DefaultShutdownTimeout: FiniteDuration = 10.seconds
}
