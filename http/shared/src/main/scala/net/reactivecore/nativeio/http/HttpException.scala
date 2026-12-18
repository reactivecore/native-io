package net.reactivecore.nativeio.http

import java.io.IOException

import sttp.model.StatusCode

/**
 * A received message is malformed, unsupported or exceeds the [[HttpLimits]], or a response does not grant what the
 * client asked for.
 *
 * @param status
 *   the status a server answers such a message with, also when a client received it; the response's own status when a
 *   valid response does not grant the request
 */
class HttpException(val status: StatusCode, message: String) extends IOException(message)
