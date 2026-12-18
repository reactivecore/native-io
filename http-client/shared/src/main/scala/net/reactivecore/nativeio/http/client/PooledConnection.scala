package net.reactivecore.nativeio.http.client

import scala.concurrent.duration.{Deadline, Duration, FiniteDuration}

import sttp.model.Uri

import net.reactivecore.nativeio.{Connection, Deadlines, TcpConnection, Tls}
import net.reactivecore.nativeio.http.HttpClientConnection

/** A connection of a [[ConnectionPool]] to `origin`. */
private[client] final class PooledConnection(
    val origin: Origin,
    connection: Connection,
    val http: HttpClientConnection
) extends AutoCloseable {

  // When the last request ended; `None` before the end of the first one
  private var idleSince = Option.empty[Deadline]

  /** Whether the connection has served a request before. */
  def isReused: Boolean = idleSince.isDefined

  /** Returns how long ago the last request ended. */
  def idleTime: FiniteDuration = idleSince.fold(Duration.Zero)(Deadline.now - _)

  /** Whether the connection can take a request; not while the thread is interrupted, which it stays. */
  def isReusable: Boolean = {
    try {
      http.isReusable
    } catch {
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        false
    }
  }

  /** Records the end of a request and lifts its deadline. */
  def markIdle(): Unit = {
    idleSince = Some(Deadline.now)
    setDeadline(None)
  }

  /** Limits reads and writes. */
  def setDeadline(deadline: Option[Deadline]): Unit = {
    connection.readDeadline = deadline
    connection.writeDeadline = deadline
  }

  def close(): Unit = connection.close()
}

private[client] object PooledConnection {

  /**
   * Connects to `origin`, with TLS if it asks for it.
   *
   * @throws java.net.SocketTimeoutException
   *   when `deadline` or the connect timeout passes
   * @throws java.io.IOException
   *   when the server cannot be reached or the TLS handshake fails
   */
  def open(origin: Origin, deadline: Option[Deadline], options: HttpClientOptions): PooledConnection = {
    val limit      = (options.connect.timeout.map(_.fromNow) ++ deadline).minOption
    val timeout    = limit.map(_.timeLeft)
    if (timeout.exists(_ <= Duration.Zero)) {
      throw Deadlines.expired()
    }
    val tcp        = TcpConnection.connect(origin.host, origin.port, options.connect.copy(timeout = timeout))
    val connection =
      if (origin.isSecure) {
        tcp.readDeadline = limit
        tcp.writeDeadline = limit
        Tls.client(tcp, origin.host, options.tls)
      } else {
        tcp
      }
    new PooledConnection(origin, connection, new HttpClientConnection(connection, options.limits))
  }
}

/**
 * The server part of a URI: what connections are kept apart by.
 *
 * @param isSecure
 *   whether the scheme is `https`
 * @param host
 *   host name or IP address, without brackets
 * @param port
 *   the port
 */
private[client] final case class Origin(isSecure: Boolean, host: String, port: Int)

private[client] object Origin {

  /** Port of `http` URIs without one. */
  private val HttpPort = 80

  /** Port of `https` URIs without one. */
  private val HttpsPort = 443

  /**
   * Returns the origin of `uri`.
   *
   * @throws IllegalArgumentException
   *   when `uri` is not an absolute `http` or `https` URI
   */
  def of(uri: Uri): Origin = {
    val isSecure = uri.scheme.map(lowerCase) match {
      case Some("http")  => false
      case Some("https") => true
      case _             => throw new IllegalArgumentException("The URI of a request needs the scheme http or https")
    }
    val host     = lowerCase(encodedHost(uri).stripPrefix("[").stripSuffix("]"))
    require(host.nonEmpty, "The URI of a request needs a host")
    Origin(isSecure, host, uri.port.getOrElse(if (isSecure) HttpsPort else HttpPort))
  }

  /** Returns the value of the `Host` header for `uri`. */
  def hostHeader(uri: Uri): String = encodedHost(uri) + uri.port.fold("")(port => s":$port")

  /** Returns `text` in lower case, whatever the default locale. */
  private def lowerCase(text: String): String = text.map(_.toLower)

  /** Returns the host in ASCII, an IPv6 address in brackets. */
  private def encodedHost(uri: Uri): String = uri.authority.fold("")(_.hostSegment.encoded)
}
