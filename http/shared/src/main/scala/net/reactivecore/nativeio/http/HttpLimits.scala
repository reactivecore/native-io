package net.reactivecore.nativeio.http

/**
 * Limits for received messages.
 *
 * @param maxStartLine
 *   most bytes of a request line or status line
 * @param maxHeaders
 *   most bytes of all header lines together; applies to trailers as well
 * @param maxBody
 *   most bytes of a body; `None` for no limit
 * @param maxDrain
 *   most bytes of an unread request body that a server skips to keep the connection
 */
case class HttpLimits(
    maxStartLine: Int = 8 * 1024,
    maxHeaders: Int = 16 * 1024,
    maxBody: Option[Long] = None,
    maxDrain: Int = 64 * 1024
)
