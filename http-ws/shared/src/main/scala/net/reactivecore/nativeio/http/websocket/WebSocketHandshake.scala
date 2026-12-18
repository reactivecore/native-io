package net.reactivecore.nativeio.http.websocket

import java.nio.charset.StandardCharsets.ISO_8859_1
import java.util.Base64
import scala.util.Try

import sttp.model.{HasHeaders, Header, HeaderNames, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, HttpVersion, RequestHead, ResponseHead, StrongRandom}

/** The opening handshake of RFC 6455, section 4. */
object WebSocketHandshake {

  /** The version of the protocol this library speaks. */
  val Version: String = "13"

  /**
   * Checks the request to open a WebSocket, and builds the response that accepts it.
   *
   * @param request
   *   the request
   * @param choose
   *   picks one of the subprotocols the client offers, in its order, or none
   * @return
   *   the response with status 101; or the refusal to send instead: 400 for an invalid request or one with a body, 426
   *   with the supported version for another one
   * @throws IllegalArgumentException
   *   when `choose` picks a subprotocol the client did not offer
   */
  def accept(request: RequestHead, choose: Seq[String] => Option[String] = _ => None): HandshakeAnswer = {
    val keys = request.headers(HeaderNames.SecWebSocketKey)
    if (request.method != Method.GET || request.version != HttpVersion.Http11 || hasBody(request)) {
      HandshakeAnswer.Refused(ResponseHead(StatusCode.BadRequest))
    } else if (
      !hasToken(request, HeaderNames.Upgrade, Upgrade) || !hasToken(request, HeaderNames.Connection, Connect)
    ) {
      HandshakeAnswer.Refused(ResponseHead(StatusCode.BadRequest))
    } else if (request.headers(HeaderNames.SecWebSocketVersion) != Seq(Version)) {
      val supported = Seq(Header(HeaderNames.SecWebSocketVersion, Version))
      HandshakeAnswer.Refused(ResponseHead(StatusCode.UpgradeRequired, supported))
    } else if (keys.size != 1 || !Try(Base64.getDecoder.decode(keys.head)).toOption.exists(_.length == KeyBytes)) {
      HandshakeAnswer.Refused(ResponseHead(StatusCode.BadRequest))
    } else {
      val offered = tokens(request, HeaderNames.SecWebSocketProtocol, lower = false)
      val chosen  = choose(offered)
      require(chosen.forall(offered.contains), s"The client did not offer the subprotocol ${chosen.getOrElse("")}")
      val headers = Seq(
        Header(HeaderNames.Upgrade, Upgrade),
        Header(HeaderNames.Connection, "Upgrade"),
        Header(HeaderNames.SecWebSocketAccept, acceptValue(keys.head))
      ) ++ chosen.map(Header(HeaderNames.SecWebSocketProtocol, _))
      HandshakeAnswer.Accepted(ResponseHead(StatusCode.SwitchingProtocols, headers))
    }
  }

  /** Builds the request of a client to open a WebSocket; returns it with its key. */
  private[websocket] def request(host: String, target: String, subprotocols: Seq[String]): (RequestHead, String) = {
    val key     = Base64.getEncoder.encodeToString(StrongRandom.bytes(KeyBytes))
    val headers = Seq(
      Header(HeaderNames.Host, host),
      Header(HeaderNames.Upgrade, Upgrade),
      Header(HeaderNames.Connection, "Upgrade"),
      Header(HeaderNames.SecWebSocketKey, key),
      Header(HeaderNames.SecWebSocketVersion, Version)
    ) ++ Option.when(subprotocols.nonEmpty)(Header(HeaderNames.SecWebSocketProtocol, subprotocols.mkString(", ")))
    (RequestHead(Method.GET, target, headers), key)
  }

  /**
   * Checks the server's response to the request with `key`.
   *
   * @return
   *   the subprotocol the server chose
   * @throws HttpException
   *   with the status of the response, when it does not open the WebSocket
   */
  private[websocket] def verify(response: ResponseHead, key: String, offered: Seq[String]): Option[String] = {
    val chosen = response.headers(HeaderNames.SecWebSocketProtocol)
    val opens  = response.status == StatusCode.SwitchingProtocols &&
      hasToken(response, HeaderNames.Upgrade, Upgrade) &&
      hasToken(response, HeaderNames.Connection, Connect) &&
      response.headers(HeaderNames.SecWebSocketAccept) == Seq(acceptValue(key)) &&
      chosen.size <= 1 && chosen.forall(offered.contains)
    if (!opens) {
      throw new HttpException(response.status, s"The server did not open the WebSocket: $response")
    }
    chosen.headOption
  }

  /** The `Sec-WebSocket-Accept` value for `key`. */
  private[websocket] def acceptValue(key: String): String = {
    Base64.getEncoder.encodeToString(Sha1.hash((key + Guid).getBytes(ISO_8859_1)))
  }

  /** Whether `request` announces a body. */
  private def hasBody(request: RequestHead): Boolean = {
    request.header(HeaderNames.TransferEncoding).isDefined ||
    request.headers(HeaderNames.ContentLength).exists(_.trim != "0")
  }

  private def hasToken(head: HasHeaders, name: String, token: String): Boolean = {
    tokens(head, name, lower = true).contains(token)
  }

  /** The comma-separated values of all headers `name`. */
  private def tokens(head: HasHeaders, name: String, lower: Boolean): Seq[String] = {
    head.headers(name).flatMap(_.split(',')).map(_.trim).filter(_.nonEmpty).map(t => if (lower) t.toLowerCase else t)
  }

  /** The value of `Upgrade` that asks for a WebSocket, in lower case. */
  private val Upgrade = "websocket"

  /** The token of `Connection` that asks for an upgrade, in lower case. */
  private val Connect = "upgrade"

  /** Bytes of the key of a client. */
  private val KeyBytes = 16

  /** The value RFC 6455 appends to a key before hashing it. */
  private val Guid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
}

/** The answer of [[WebSocketHandshake.accept]] to a request to open a WebSocket. */
enum HandshakeAnswer {

  /**
   * Accepts the request.
   *
   * @param response
   *   the response with status 101
   */
  case Accepted(response: ResponseHead)

  /**
   * Refuses the request.
   *
   * @param response
   *   the response to send instead of opening the WebSocket
   */
  case Refused(response: ResponseHead)
}
