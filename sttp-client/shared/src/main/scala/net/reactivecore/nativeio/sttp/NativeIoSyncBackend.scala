package net.reactivecore.nativeio.sttp

import java.io.UnsupportedEncodingException
import scala.concurrent.duration.FiniteDuration

import sttp.capabilities.Effect
import sttp.client4.{GenericRequest, Response, SttpClientException, SyncBackend}
import sttp.client4.wrappers.FollowRedirectsBackend
import sttp.model._
import sttp.shared.Identity

import net.reactivecore.nativeio.http
import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.client.{ClientRequest, HttpClient, HttpClientOptions}

/**
 * Creates sttp backends that send requests with an [[HttpClient]].
 *
 * The `readTimeout` of a request limits the whole exchange, in place of the client's `requestTimeout`. Compression is
 * not supported: unless the request has `disableAutoDecompression`, it asks for an uncompressed response and fails with
 * a `SttpClientException.ReadException` when the response is compressed all the same. A request with
 * `compressRequestBody` fails with an `UnsupportedOperationException`. Responses are read into memory, except for those
 * saved to a file.
 */
object NativeIoSyncBackend {

  /**
   * Creates a backend with a client of its own, which follows redirects as sttp's own backends do.
   *
   * @param options
   *   options of the client
   * @return
   *   the backend; closing it closes the client
   */
  def apply(options: HttpClientOptions = HttpClientOptions()): SyncBackend = {
    FollowRedirectsBackend(new NativeIoSyncBackend(new HttpClient(options), closesClient = true))
  }

  /**
   * Creates a backend over `client`, which follows redirects as sttp's own backends do.
   *
   * @param client
   *   sends the requests; stays open when the backend is closed
   * @return
   *   the backend
   */
  def usingClient(client: HttpClient): SyncBackend = {
    FollowRedirectsBackend(new NativeIoSyncBackend(client, closesClient = false))
  }
}

private final class NativeIoSyncBackend(client: HttpClient, closesClient: Boolean) extends SyncBackend {

  override def send[T](request: GenericRequest[T, Any & Effect[Identity]]): Response[T] = {
    SttpClientException.adjustExceptions[Identity, Response[T]](monad)(exchange(request)) {
      SttpClientException.defaultExceptionToSttpClientException(request, _)
    }
  }

  override def close(): Unit = {
    if (closesClient) {
      client.close()
    }
  }

  private def exchange[T](request: GenericRequest[T, Any & Effect[Identity]]): Response[T] = {
    if (request.options.compressRequestBody.isDefined) {
      throw new UnsupportedOperationException("Compressed request bodies are not supported")
    }
    val (headers, body) = RequestBodies.convert(request.body, acceptedHeaders(request))
    val timeout         = request.options.readTimeout match {
      case finite: FiniteDuration => Some(finite)
      case _                      => None
    }
    client.send(ClientRequest(request.method, request.uri, headers, body), timeout) { response =>
      receive(request, response)
    }
  }

  /** Returns the headers of `request`, asking for an uncompressed response if sttp would have to decompress it. */
  private def acceptedHeaders(request: GenericRequest[?, ?]): Seq[Header] = {
    if (request.options.decompressResponseBody) {
      request.headers.filterNot(_.is(HeaderNames.AcceptEncoding)) :+ Header(HeaderNames.AcceptEncoding, "identity")
    } else {
      request.headers
    }
  }

  /**
   * Checks that `received` needs no decompression.
   *
   * @throws java.io.UnsupportedEncodingException
   *   when it has a compressed body that `request` wants to be decompressed
   */
  private def checkEncoding(request: GenericRequest[?, ?], received: ResponseHead): Unit = {
    val isEmpty = request.method == Method.HEAD ||
      received.status == StatusCode.NoContent || received.status == StatusCode.NotModified
    if (request.options.decompressResponseBody && !isEmpty) {
      received.header(HeaderNames.ContentEncoding).filterNot(_.equalsIgnoreCase("identity")).foreach { encoding =>
        throw new UnsupportedEncodingException(s"Unsupported encoding: $encoding")
      }
    }
  }

  private def receive[T](request: GenericRequest[T, ?], received: http.Response): Response[T] = {
    checkEncoding(request, received.head)
    val status                = received.head.status
    val text                  = StatusText.default(status).getOrElse("")
    val metadata              = ResponseMetadata(status, text, received.head.headers)
    val options               = request.options
    val body                  = new ResponseStream(received.body, options.maxResponseBodyLength, () => options.onBodyReceived(metadata))
    val value                 = ResponseBodies(request.response, metadata, Left(body))
    val sent: RequestMetadata = request.onlyMetadata
    Response(value, status, text, received.head.headers, Nil, sent)
  }
}
