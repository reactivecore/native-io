package net.reactivecore.nativeio.http

import java.io.IOException

import sttp.model.StatusCode

/**
 * A received message is malformed, unsupported or exceeds the [[HttpLimits]], or a response does not grant what the
 * client asked for.
 *
 * @param status
 *   the status a server answers a request with for this failure, also when a client received such a response; the
 *   status of the response when it does not grant the request
 */
class HttpException(val status: StatusCode, message: String) extends IOException(message)
