package net.reactivecore.nativeio.http.websocket

import java.io.IOException

/**
 * The peer broke the WebSocket protocol; the WebSocket was closed with `code`.
 *
 * @param code
 *   the close code of RFC 6455 sent to the peer, such as 1002 for a protocol error
 */
final class WebSocketProtocolException(val code: Int, message: String) extends IOException(message)
