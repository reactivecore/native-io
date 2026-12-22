package net.reactivecore.nativeio.sttpclient

import java.io.UnsupportedEncodingException
import scala.concurrent.duration.FiniteDuration

import sttp.capabilities.Effect
import sttp.client4.{GenericRequest, Response, SttpClientException, SyncBackend}
import sttp.model._
import sttp.shared.Identity

import net.reactivecore.nativeio.http
import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.client.{ClientRequest, HttpClient, HttpClientOptions, RedirectRules}

/**
 * Creates sttp backends that send requests with an [[HttpClient]].
 *
 * The `readTimeout`, `followRedirects`, `maxRedirects` and `redirectToGet` of a request replace the client's
 * `requestTimeout` and its handling of redirects; the `history` of a response stays empty. A compressed response fails
 * with a `SttpClientException.ReadException` unless the request has `disableAutoDecompression`; a request with
 * `compressRequestBody` fails with an `UnsupportedOperationException`.
 */
object NativeIoSyncBackend {

  /**
   * Creates a backend with a client of its own.
   *
   * @param options
   *   options of the client
   * @return
   *   the backend; closing it closes the client
   */
  def apply(options: HttpClientOptions = HttpClientOptions()): SyncBackend = {
    new NativeIoSyncBackend(new HttpClient(options), closesClient = true)
  }

  /**
   * Creates a backend over `client`.
   *
   * @param client
   *   sends the requests; stays open when the backend is closed
   * @return
   *   the backend
   */
  def usingClient(client: HttpClient): SyncBackend = new NativeIoSyncBackend(client, closesClient = false)

  /** The methods that `redirectToGet` turns into a `GET` after `301` or `302`. */
  private val RedirectToGet: Set[Method] = Set(Method.POST, Method.PUT)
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
    val options         = request.options
    val rules           = RedirectRules(
      max = if (options.followRedirects) options.maxRedirects else 0,
      toGet = if (options.redirectToGet) NativeIoSyncBackend.RedirectToGet else Set.empty
    )
    client.send(ClientRequest(request.method, request.uri, headers, body), timeout, rules) { (response, unfollowed) =>
      if (unfollowed && options.followRedirects) {
        throw new SttpClientException.TooManyRedirectsException(request, options.maxRedirects)
      }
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
      val encoding = received.header(HeaderNames.ContentEncoding).map(_.trim)
      encoding.filterNot(value => value.isEmpty || value.equalsIgnoreCase("identity")).foreach { compressed =>
        throw new UnsupportedEncodingException(s"Unsupported encoding: $compressed")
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
