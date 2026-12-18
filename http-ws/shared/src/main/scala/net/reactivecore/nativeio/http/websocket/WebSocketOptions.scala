package net.reactivecore.nativeio.http.websocket

import scala.concurrent.duration._

/**
 * Settings of a [[WebSocket]].
 *
 * @param maxFrameBytes
 *   most bytes in the payload of a received frame, at least 1; a larger one closes the WebSocket with 1009
 * @param maxMessageBytes
 *   most bytes of a received message, all of its fragments together, at least 1; a larger one closes the WebSocket with
 *   1009
 * @param autoPong
 *   whether a received ping is answered with a pong
 * @param closeTimeout
 *   how long closing waits for the close frame of the peer, and a client for the server to end the connection
 */
final case class WebSocketOptions(
    maxFrameBytes: Int = WebSocketOptions.DefaultMaxFrameBytes,
    maxMessageBytes: Int = WebSocketOptions.DefaultMaxMessageBytes,
    autoPong: Boolean = true,
    closeTimeout: FiniteDuration = WebSocketOptions.DefaultCloseTimeout
) {
  require(maxFrameBytes > 0, s"Invalid maxFrameBytes: $maxFrameBytes")
  require(maxMessageBytes > 0, s"Invalid maxMessageBytes: $maxMessageBytes")
}

/** Defaults of [[WebSocketOptions]]. */
object WebSocketOptions {

  /** Default for the most bytes in the payload of a received frame: 1 MiB. */
  val DefaultMaxFrameBytes: Int = 1024 * 1024

  /** Default for the most bytes of a received message: 1 MiB. */
  val DefaultMaxMessageBytes: Int = 1024 * 1024

  /** Default for how long closing waits for the peer. */
  val DefaultCloseTimeout: FiniteDuration = 5.seconds
}
