package net.reactivecore.nativeio.http.message

import sttp.model.{HasHeaders, Header, HeaderNames}

import net.reactivecore.nativeio.http.HttpVersion

/** The headers that tell where a message ends and whether another one follows it. */
private[http] object Framing {

  /** Whether the sender of a message keeps the connection open after it; never for HTTP/1.0. */
  def keepsConnection(message: HasHeaders, version: HttpVersion): Boolean = {
    version == HttpVersion.Http11 && !hasElement(message, HeaderNames.Connection, "close")
  }

  /** Whether the client of a request waits for `100 Continue`. */
  def expectsContinue(message: HasHeaders, version: HttpVersion): Boolean = {
    version == HttpVersion.Http11 && hasElement(message, HeaderNames.Expect, "100-continue")
  }

  /** Returns the header for a body of the given length, if there is one. */
  def header(length: BodyLength): Option[Header] = length match {
    case BodyLength.Fixed(bytes) => Some(Header.contentLength(bytes))
    case BodyLength.Chunked      => Some(Header(HeaderNames.TransferEncoding, BodyLength.ChunkedCoding))
    case BodyLength.UntilEnd     => None
  }

  /**
   * Returns the `Content-Length` of a message to send.
   *
   * @throws IllegalArgumentException
   *   when it is malformed or the message has a `Transfer-Encoding`
   */
  def declaredLength(message: HasHeaders): Option[Long] = {
    require(message.header(HeaderNames.TransferEncoding).isEmpty, "Transfer-Encoding is set by the connection")
    BodyLength.contentLength(message).fold(problem => throw new IllegalArgumentException(problem), identity)
  }

  private def hasElement(message: HasHeaders, name: String, element: String): Boolean = {
    Syntax.listElements(message.headers(name)).contains(element)
  }
}
