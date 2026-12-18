package net.reactivecore.nativeio.http.server

import sttp.model.{Header, StatusCode}

import net.reactivecore.nativeio.Connection
import net.reactivecore.nativeio.http.{BodyWriter, HttpServerConnection, ResponseHead}

/**
 * Sends the response to a request of a served connection; ends the connection when the server stops. Records the
 * failures of sending in [[failures]].
 *
 * @param switching
 *   runs around a switch of protocols
 */
private[server] final class ServedResponse(
    http: HttpServerConnection,
    stopping: () => Boolean,
    switching: ServedResponse.Switching = ServedResponse.NoSwitching
) extends ResponseSender {
  @volatile private var sent: Option[StatusCode] = None

  /** The failures of writing the response. */
  val failures = new FailureRecorder()

  /** Returns the status of the response, once it was started. */
  def status: Option[StatusCode] = sent

  def write(head: ResponseHead, body: Array[Byte] = Array.emptyByteArray): Unit = {
    prepare()
    failures.record(http.writeResponse(head, body))
    sent = Some(head.status)
  }

  def start(head: ResponseHead): BodyWriter = {
    prepare()
    val writer = failures.record(http.startResponse(head))
    sent = Some(head.status)
    new RecordedWriter(writer)
  }

  def switchProtocols(head: ResponseHead): Connection = {
    require(head.status == StatusCode.SwitchingProtocols, "Switching protocols needs status 101")
    if (http.state != HttpServerConnection.State.AwaitingResponse || !http.isBodyRead) {
      throw new IllegalStateException("A response was started, or the request body is not read")
    }
    switching.prepare()
    val switched = failures.record(http.switchProtocols(head))
    sent = Some(head.status)
    switching.switched()
    switched
  }

  private def prepare(): Unit = {
    if (stopping()) {
      http.closeAfterResponse()
    }
  }

  /** Writes through `writer`, recording its failures. */
  private final class RecordedWriter(writer: BodyWriter) extends BodyWriter {
    def write(buffer: Array[Byte], offset: Int, length: Int): Unit = {
      failures.record(writer.write(buffer, offset, length))
    }

    def flush(): Unit = failures.record(writer.flush())

    def finish(trailers: Seq[Header]): Unit = failures.record(writer.finish(trailers))
  }
}

private[server] object ServedResponse {

  /** Runs on the handler's thread around a switch of protocols. */
  trait Switching {

    /** Runs before the response is sent. */
    def prepare(): Unit

    /** Runs after the response was sent. */
    def switched(): Unit
  }

  /** Does nothing around a switch. */
  object NoSwitching extends Switching {
    def prepare(): Unit = ()

    def switched(): Unit = ()
  }
}
