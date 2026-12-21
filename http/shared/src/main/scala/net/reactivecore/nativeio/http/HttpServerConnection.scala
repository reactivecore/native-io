package net.reactivecore.nativeio.http

import sttp.model.{Header, HeaderNames, Method, StatusCode}

import net.reactivecore.nativeio.Connection
import net.reactivecore.nativeio.http.HttpServerConnection.State
import net.reactivecore.nativeio.http.message._

/**
 * The server side of an HTTP/1.1 connection: reads requests and writes one response to each, in turn.
 *
 * Not thread-safe, except for `awaitRequest`. Has to be closed, also after an exception. Interim responses (1xx) and
 * tunnels (2xx to `CONNECT`) are not supported; `switchProtocols` hands the connection over to another protocol.
 *
 * @param connection
 *   the connection to the client
 * @param limits
 *   limits for received requests
 */
final class HttpServerConnection(connection: Connection, limits: HttpLimits = HttpLimits()) extends AutoCloseable {
  private val input  = new MessageInput(connection)
  private val output = new MessageOutput(connection)

  @volatile private var current = State.AwaitingRequest

  // Whether another request may follow the current one; false until that one is accepted
  private var keepsConnection = true

  // Whether the next response ends the connection regardless of the request
  private var closing = false

  // Method and version of the current request; GET and HTTP/1.0 while its request line is unknown
  private var method  = Method.GET
  private var version = HttpVersion.Http10

  // Body of the current request, or of the last one until the next arrives
  @volatile private var body: Option[RequestBody] = None

  /** Returns where the connection is in the exchange of a request and its response. */
  def state: State = current

  /**
   * Whether the connection may serve another request once the current response is finished; `false` after a failed
   * write.
   */
  def isReusable: Boolean = keepsConnection && output.isIntact

  /** Whether the body of the current request was read to its end; `true` before the first request. */
  def isBodyRead: Boolean = body.forall(_.isFinished)

  /**
   * Waits until the next request begins, skipping what is left of the previous request's body. Consumes nothing of the
   * next request.
   *
   * Once the body of the current request is read, this may run on another thread while the response is written; it then
   * notices a client that disconnects.
   *
   * @return
   *   whether bytes of a request arrived; `false` at the end of the connection, also of the client's direction, or when
   *   the skipped body is longer than the `maxDrainBytes` of the limits
   * @throws java.net.SocketTimeoutException
   *   when the read deadline of the connection passes; this can be called again
   */
  def awaitRequest(): Boolean = body.forall(_.drain(limits.maxDrainBytes)) && !input.atEnd()

  /**
   * Reads the next request, blocking until it arrives. Skips what is left of the previous request's body.
   *
   * @return
   *   the request, or `None` when no further request can follow on this connection
   * @throws HttpException
   *   when the request is refused; a response with the exception's status may then be written
   * @throws java.net.SocketTimeoutException
   *   when the read deadline of the connection passes; a response may then be written if the request had begun,
   *   otherwise this can be called again
   * @throws java.io.EOFException
   *   when the connection ends within the request
   * @throws IllegalStateException
   *   when the response to the previous request is not finished
   */
  def readRequest(): Option[Request] = {
    checkState(current == State.AwaitingRequest, "The previous response is not finished")
    if (!isReusable || !awaitRequest()) {
      keepsConnection = false
      None
    } else {
      current = State.AwaitingResponse
      keepsConnection = false
      method = Method.GET
      version = HttpVersion.Http10
      body = None
      val request = HeadReader.readRequestLine(input, limits).map(receive)
      if (request.isEmpty) {
        current = State.AwaitingRequest
      }
      request
    }
  }

  /**
   * Writes a complete response. Adds `Content-Length`, and `Connection: close` if no further request can follow.
   *
   * @param head
   *   status and headers
   * @param body
   *   the body; dropped for `HEAD` requests and for the statuses 204 and 304
   * @throws IllegalArgumentException
   *   when `head` is invalid or its `Content-Length` differs from the length of `body`; nothing is sent then
   * @throws IllegalStateException
   *   when there is no request to answer
   */
  def writeResponse(head: ResponseHead, body: Array[Byte] = Array.emptyByteArray): Unit = {
    val declared = Framing.declaredLength(head)
    val dropped  = BodyLength.isBodiless(method, head.status)
    require(dropped || declared.forall(_ == body.length), "Content-Length differs from the length of the body")
    val writer   = start(head, BodyLength.Fixed(body.length), streamed = false)
    writer.write(body, 0, body.length)
    writer.finish()
  }

  /**
   * Starts a response whose body is written piece by piece. Without a `Content-Length` in `head`, the body is sent
   * chunked, or until the end of the connection to a client with HTTP/1.0. A client waiting for `100 Continue` gets it
   * first; the request body stays readable while the response is written.
   *
   * @param head
   *   status and headers
   * @return
   *   writes the body; has to be finished before the next request
   * @throws IllegalArgumentException
   *   when `head` is invalid; nothing is sent then
   * @throws IllegalStateException
   *   when there is no request to answer
   */
  def startResponse(head: ResponseHead): BodyWriter = {
    val chunks     = version == HttpVersion.Http11 && head.version == HttpVersion.Http11
    val undeclared = if (chunks) BodyLength.Chunked else BodyLength.UntilEnd
    start(head, Framing.declaredLength(head).fold(undeclared)(BodyLength.Fixed(_)), streamed = true)
  }

  /**
   * Answers the current request with `101 Switching Protocols` and hands the connection over to the new protocol. No
   * further request is read.
   *
   * @param head
   *   the response, with status 101 and the headers of the new protocol
   * @return
   *   the connection in the new protocol, starting after the request; has to be closed
   * @throws IllegalArgumentException
   *   when the status of `head` is not 101; nothing is sent then
   * @throws IllegalStateException
   *   when there is no request to answer, or its body is not read to the end
   */
  def switchProtocols(head: ResponseHead): Connection = {
    checkState(current == State.AwaitingResponse, "There is no request to answer")
    checkState(isBodyRead, "The request body is not read")
    require(head.status == StatusCode.SwitchingProtocols, "Switching protocols needs status 101")
    HeadWriter.writeResponse(output, head)
    output.flush()
    keepsConnection = false
    current = State.Switched
    new SwitchedConnection(input, () => input.hasBuffered, connection)
  }

  /** Lets the next response end the connection with `Connection: close`, whatever the request asks for. */
  def closeAfterResponse(): Unit = closing = true

  /** Closes the underlying connection. */
  def close(): Unit = connection.close()

  private def receive(requestLine: RequestHead): Request = {
    method = requestLine.method
    version = requestLine.version
    val head        = HeadReader.readRequestHeaders(requestLine, input, limits)
    val reader      = BodyReader(input, BodyLength.ofRequest(head, limits), limits)
    val requestBody = new RequestBody(reader, Framing.expectsContinue(head, head.version), () => sendContinue())
    body = Some(requestBody)
    keepsConnection = Framing.keepsConnection(head, head.version)
    new Request(head, requestBody)
  }

  /** Sends `head`; a `streamed` response asks a waiting client for the request body first, others give it up. */
  private def start(head: ResponseHead, length: BodyLength, streamed: Boolean): BodyWriter = {
    checkState(current == State.AwaitingResponse, "There is no request to answer")
    require(!head.status.isInformational, "Interim responses are not supported")
    require(!BodyLength.startsTunnel(method, head.status), "Tunnels are not supported")
    if (streamed) {
      body.foreach(_.continueIfWaiting())
    }
    val bodyLength = if (BodyLength.isBodiless(method, head.status)) None else Some(length)
    val keeps      =
      keepsConnection && !closing && body.forall(_.isReadable) && Framing.keepsConnection(head, head.version)
    HeadWriter.writeResponse(output, head.copy(headers = completeHeaders(head, bodyLength, keeps = keeps)))
    body.foreach(_.abandonIfWaiting())
    keepsConnection = keeps
    current = State.Responding
    new MessageBodyWriter(output, bodyLength, () => current = State.AwaitingRequest)
  }

  private def completeHeaders(head: ResponseHead, length: Option[BodyLength], keeps: Boolean): Seq[Header] = {
    val framing = length.flatMap(Framing.header).filter(header => head.header(header.name).isEmpty)
    val close   = Option.when(!keeps && Framing.keepsConnection(head, HttpVersion.Http11)) {
      Header(HeaderNames.Connection, "close")
    }
    val headers = if (head.status == StatusCode.NoContent) {
      head.headers.filterNot(_.is(HeaderNames.ContentLength))
    } else {
      head.headers
    }
    headers ++ framing ++ close
  }

  private def sendContinue(): Unit = {
    HeadWriter.writeResponse(output, ResponseHead(StatusCode.Continue))
    output.flush()
  }

  private def checkState(valid: Boolean, message: String): Unit = {
    if (!valid) {
      throw new IllegalStateException(message)
    }
  }
}

/** Types of [[HttpServerConnection]]. */
object HttpServerConnection {

  /** Where a server connection is in the exchange of a request and its response. */
  enum State {

    /** Ready to read the next request; the response to the previous one is finished. */
    case AwaitingRequest

    /** A request was read, or refused while it was read; no response is started. */
    case AwaitingResponse

    /** A response is started but not finished. */
    case Responding

    /** The connection was handed over to another protocol. */
    case Switched
  }
}
