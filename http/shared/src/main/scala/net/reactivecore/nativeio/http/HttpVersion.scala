package net.reactivecore.nativeio.http

/**
 * A supported version of HTTP.
 *
 * @param text
 *   the version as it stands in a message, such as `HTTP/1.1`
 */
enum HttpVersion(val text: String) {
  case Http10 extends HttpVersion("HTTP/1.0")
  case Http11 extends HttpVersion("HTTP/1.1")
}
