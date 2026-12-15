package net.reactivecore.nativeio.tapir

import java.net.InetSocketAddress

import sttp.model.{Header, HeaderNames, Method, QueryParams, Uri}
import sttp.tapir.{AttributeKey, AttributeMap}
import sttp.tapir.model.{ConnectionInfo => TapirConnectionInfo, ServerRequest}

import net.reactivecore.nativeio.http.Request
import net.reactivecore.nativeio.http.server.ConnectionInfo

/** A request of the HTTP server, as tapir sees it. */
private[tapir] final case class TapirRequest(
    connection: ConnectionInfo,
    request: Request,
    uri: Uri,
    attributes: AttributeMap = AttributeMap.Empty
) extends ServerRequest {

  def protocol: String = request.head.version.text

  def connectionInfo: TapirConnectionInfo = {
    TapirConnectionInfo(local = Some(connection.local), remote = Some(connection.remote), secure = Some(false))
  }

  def underlying: Any = request

  def pathSegments: List[String] = uri.pathSegments.segments.map(_.v).filter(_.nonEmpty).toList

  def queryParameters: QueryParams = uri.params

  def method: Method = request.head.method

  def headers: Seq[Header] = request.head.headers

  def attribute[T](key: AttributeKey[T]): Option[T] = attributes.get(key)

  def attribute[T](key: AttributeKey[T], value: T): TapirRequest = copy(attributes = attributes.put(key, value))

  def withUnderlying(underlying: Any): ServerRequest = copy(request = underlying.asInstanceOf[Request])
}

private[tapir] object TapirRequest {

  /**
   * Returns the request with its URI, made of the `Host` header and the request target.
   *
   * @return
   *   the request, or why its URI is invalid
   */
  def from(connection: ConnectionInfo, request: Request): Either[String, TapirRequest] = {
    val target = request.head.target
    val host   = request.head.header(HeaderNames.Host).getOrElse(authority(connection.local))
    val uri    = if (target.startsWith("/")) {
      Uri.parse(s"http://$host$target")
    } else if (target == "*") {
      Uri.parse(s"http://$host")
    } else {
      Uri.parse(target)
    }
    uri.map(TapirRequest(connection, request, _))
  }

  /** Returns `host:port` of `address`, with an IPv6 host in brackets. */
  private def authority(address: InetSocketAddress): String = {
    val host = address.getHostString
    if (host.contains(":")) s"[$host]:${address.getPort}" else s"$host:${address.getPort}"
  }
}
