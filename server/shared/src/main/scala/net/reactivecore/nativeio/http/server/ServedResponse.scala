package net.reactivecore.nativeio.http.server

import sttp.model.StatusCode

import net.reactivecore.nativeio.http.{BodyWriter, HttpServerConnection, ResponseHead}

/** Sends the response to a request of a served connection; ends the connection when the server stops. */
private[server] final class ServedResponse(http: HttpServerConnection, stopping: () => Boolean) extends ResponseSender {
  @volatile private var sent: Option[StatusCode] = None

  /** Returns the status of the response, once it was started. */
  def status: Option[StatusCode] = sent

  def write(head: ResponseHead, body: Array[Byte] = Array.emptyByteArray): Unit = {
    prepare()
    http.writeResponse(head, body)
    sent = Some(head.status)
  }

  def start(head: ResponseHead): BodyWriter = {
    prepare()
    val writer = http.startResponse(head)
    sent = Some(head.status)
    writer
  }

  private def prepare(): Unit = {
    if (stopping()) {
      http.closeAfterResponse()
    }
  }
}
