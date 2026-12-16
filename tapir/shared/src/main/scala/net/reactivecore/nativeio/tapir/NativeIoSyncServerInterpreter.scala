package net.reactivecore.nativeio.tapir

import sttp.model.{Header, HeaderNames, StatusCode}
import sttp.monad.{IdentityMonad, MonadError}
import sttp.shared.Identity
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.interceptor.RequestResult
import sttp.tapir.server.interpreter.{BodyListener, PrepareServerEndpoints, ServerInterpreter}
import sttp.tapir.server.model.ServerResponse

import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.server.{HttpHandler, ResponseSender}

/** Answers the requests of an HTTP server with tapir endpoints. */
object NativeIoSyncServerInterpreter {

  /**
   * Returns a handler that answers requests with the first matching endpoint. A request without one gets `404 Not
   * Found`, unless an interceptor answers it; one whose URI or `Host` header is invalid gets `400 Bad Request`.
   *
   * @param endpoints
   *   the endpoints, tried in order
   * @param options
   *   tapir's interceptors
   * @return
   *   the handler, for an [[net.reactivecore.nativeio.http.server.HttpServer]]
   */
  def apply(
      endpoints: List[ServerEndpoint[OxStreams, Identity]],
      options: NativeIoSyncServerOptions = NativeIoSyncServerOptions.default
  ): HttpHandler = {
    given MonadError[Identity]                 = IdentityMonad
    given BodyListener[Identity, ResponseBody] = TapirBodyListener
    val interpreter                            = new ServerInterpreter[OxStreams, Identity, ResponseBody, OxStreams](
      PrepareServerEndpoints(endpoints),
      new TapirRequestBody(),
      new TapirToResponseBody(),
      options.interceptors,
      _ => ()
    )
    (connection, request, response) => {
      TapirRequest.from(connection, request) match {
        case Left(_)             => response.write(ResponseHead(StatusCode.BadRequest))
        case Right(tapirRequest) =>
          interpreter(tapirRequest) match {
            case RequestResult.Response(result, _) => send(result, response)
            case RequestResult.Failure(_)          => response.write(ResponseHead(StatusCode.NotFound))
          }
      }
    }
  }

  /**
   * Sends `result`, declaring the length of its body when known and the status allows a body; the connection chooses
   * the `Transfer-Encoding`.
   */
  private def send(result: ServerResponse[ResponseBody], response: ResponseSender): Unit = {
    val head = ResponseHead(result.code, result.headers.filterNot(_.is(HeaderNames.TransferEncoding)))
    result.body match {
      case None       => response.write(head)
      case Some(body) =>
        val declared = body.length.filter(_ => declaresLength(head))
        body.write(response.start(head.copy(headers = head.headers ++ declared.map(Header.contentLength))))
    }
  }

  /** Whether `head` gets a `Content-Length` of its body: it has none yet and its status allows a body. */
  private def declaresLength(head: ResponseHead): Boolean = {
    head.header(HeaderNames.ContentLength).isEmpty && head.status != StatusCode.NoContent &&
    head.status != StatusCode.NotModified
  }
}
