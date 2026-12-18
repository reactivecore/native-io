package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.net.{InetSocketAddress, SocketTimeoutException}

import sttp.model.StatusCode

import net.reactivecore.nativeio.http.{HttpException, HttpServerConnection, RequestHead, ResponseHead}
import net.reactivecore.nativeio.http.HttpServerConnection.State

/** Answers the failures around a request of `client`, and reports them to `events`. */
private[server] final class FailureAnswers(
    http: HttpServerConnection,
    events: HttpServerEvents,
    client: InetSocketAddress
) {

  /**
   * Answers a failure of reading the request body: a refused body with its status, a timeout with `408`.
   *
   * @throws java.io.IOException
   *   the failure, when the connection failed
   */
  def failReading(request: RequestHead, response: ResponseSender, failure: Throwable): Unit = {
    failure match {
      case e: HttpException          =>
        events.requestRefused(client, e.status)
        refuse(response, e.status)
      case _: SocketTimeoutException =>
        events.timedOut(client, Some(request), TimeoutPhase.Body)
        refuse(response, StatusCode.RequestTimeout)
      case e: IOException            => throw e
      case e                         => fail(request, response, e)
    }
  }

  /**
   * Answers a failure of writing the response.
   *
   * @throws java.io.IOException
   *   the failure, when the connection failed
   */
  def failWriting(request: RequestHead, response: ResponseSender, failure: Throwable): Unit = {
    failure match {
      case _: SocketTimeoutException =>
        events.timedOut(client, Some(request), TimeoutPhase.Response)
        refuse(response, StatusCode.RequestTimeout)
      case e: IOException            => throw e
      case e                         => fail(request, response, e)
    }
  }

  /** Reports a failure of the handler and answers with `500` if no response was started. */
  def fail(request: RequestHead, response: ResponseSender, failure: Throwable): Unit = {
    events.failed(client, Some(request), failure)
    if (canRespond) {
      response.write(ResponseHead(StatusCode.InternalServerError))
    }
  }

  /** Answers with `status` and ends the connection; a failure to send is ignored. */
  def refuse(response: ResponseSender, status: StatusCode): Unit = {
    if (canRespond) {
      http.closeAfterResponse()
      try {
        response.write(ResponseHead(status))
      } catch {
        case _: IOException => ()
      }
    }
  }

  /** Whether a response to the current request can still be started. */
  def canRespond: Boolean = http.state == State.AwaitingResponse
}
