package net.reactivecore.nativeio.http.websocket

import scala.concurrent.duration._

/**
 * Settings of a [[WebSocket]].
 *
 * @param maxFrame
 *   most bytes in the payload of a received frame; a larger one closes the WebSocket with 1009
 * @param maxMessage
 *   most bytes of a received message, all of its fragments together; a larger one closes the WebSocket with 1009
 * @param autoPong
 *   whether a received ping is answered with a pong
 * @param closeTimeout
 *   how long closing waits for the close frame of the peer, and a client for the server to end the connection
 */
final case class WebSocketOptions(
    maxFrame: Int = WebSocketOptions.DefaultMaxFrame,
    maxMessage: Int = WebSocketOptions.DefaultMaxMessage,
    autoPong: Boolean = true,
    closeTimeout: FiniteDuration = WebSocketOptions.DefaultCloseTimeout
)

object WebSocketOptions {

  /** Default for the most bytes in the payload of a received frame: 1 MiB. */
  val DefaultMaxFrame: Int = 1024 * 1024

  /** Default for the most bytes of a received message: 1 MiB. */
  val DefaultMaxMessage: Int = 1024 * 1024

  /** Default for how long closing waits for the peer. */
  val DefaultCloseTimeout: FiniteDuration = 5.seconds
}
