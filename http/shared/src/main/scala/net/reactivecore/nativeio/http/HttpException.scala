package net.reactivecore.nativeio.http

import java.io.IOException

import sttp.model.StatusCode

/**
 * A received message is malformed, unsupported or exceeds the [[HttpLimits]].
 *
 * @param status
 *   the status a server answers such a request with
 */
class HttpException(val status: StatusCode, message: String) extends IOException(message)
