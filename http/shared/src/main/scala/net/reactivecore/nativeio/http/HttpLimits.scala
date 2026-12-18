package net.reactivecore.nativeio.http

/**
 * Limits for received messages.
 *
 * @param maxStartLineBytes
 *   most bytes of a request line or status line, at least 1
 * @param maxHeadBytes
 *   most bytes of all header lines together, at least 1; applies to trailers as well
 * @param maxBodyBytes
 *   most bytes of a body, at least 0; `None` for no limit
 * @param maxDrainBytes
 *   most bytes of an unread request body that a server skips to keep the connection, at least 0
 */
final case class HttpLimits(
    maxStartLineBytes: Int = HttpLimits.DefaultMaxStartLineBytes,
    maxHeadBytes: Int = HttpLimits.DefaultMaxHeadBytes,
    maxBodyBytes: Option[Long] = None,
    maxDrainBytes: Int = HttpLimits.DefaultMaxDrainBytes
) {
  require(maxStartLineBytes > 0, s"Invalid maxStartLineBytes: $maxStartLineBytes")
  require(maxHeadBytes > 0, s"Invalid maxHeadBytes: $maxHeadBytes")
  require(maxBodyBytes.forall(_ >= 0), s"Invalid maxBodyBytes: $maxBodyBytes")
  require(maxDrainBytes >= 0, s"Invalid maxDrainBytes: $maxDrainBytes")
}

/** Defaults of [[HttpLimits]]. */
object HttpLimits {

  /** Default most bytes of a request line or status line. */
  val DefaultMaxStartLineBytes: Int = 8 * 1024

  /** Default most bytes of all header lines together. */
  val DefaultMaxHeadBytes: Int = 16 * 1024

  /** Default most bytes of an unread request body that a server skips. */
  val DefaultMaxDrainBytes: Int = 64 * 1024
}
