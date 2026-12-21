package net.reactivecore.nativeio.sttpclient

import java.io.{ByteArrayInputStream, InputStream}
import java.nio.file.{Files, StandardCopyOption}

import sttp.capabilities.StreamMaxLengthExceededException
import sttp.client4.GenericWebSocketResponseAs
import sttp.client4.internal.{BodyFromResponseAs, SttpFile}
import sttp.client4.ws.{GotAWebSocketException, NotAWebSocketException}
import sttp.model.ResponseMetadata
import sttp.monad.IdentityMonad
import sttp.shared.Identity

import net.reactivecore.nativeio.ByteReader

/** Reads response bodies as the types sttp describes. */
private object ResponseBodies extends BodyFromResponseAs[Identity, InputStream, Nothing, Nothing](using IdentityMonad) {

  override protected def withReplayableBody(
      response: InputStream,
      replayableBody: Either[Array[Byte], SttpFile]
  ): InputStream = replayableBody.fold(new ByteArrayInputStream(_), _.openStream())

  override protected def regularIgnore(response: InputStream): Unit = {
    val buffer = new Array[Byte](ResponseStream.BufferSize)
    while (response.read(buffer) >= 0) {}
  }

  override protected def regularAsByteArray(response: InputStream): Array[Byte] = response.readAllBytes()

  override protected def regularAsFile(response: InputStream, file: SttpFile): SttpFile = {
    Files.copy(response, file.toPath, StandardCopyOption.REPLACE_EXISTING)
    file
  }

  override protected def regularAsInputStream(response: InputStream): InputStream = {
    new ByteArrayInputStream(response.readAllBytes())
  }

  override protected def regularAsStream(response: InputStream): (Nothing, () => Unit) = {
    throw new UnsupportedOperationException("Streaming libraries are not supported")
  }

  override protected def handleWS[T](
      responseAs: GenericWebSocketResponseAs[T, ?],
      meta: ResponseMetadata,
      ws: Nothing
  ): T = ws

  override protected def cleanupWhenNotAWebSocket(response: InputStream, e: NotAWebSocketException): Unit = ()

  override protected def cleanupWhenGotWebSocket(response: Nothing, e: GotAWebSocketException): Unit = response
}

/**
 * The body of a response as a stream.
 *
 * @param reader
 *   reads the body
 * @param limit
 *   most bytes of the body; a read beyond throws a `StreamMaxLengthExceededException`
 * @param onEnd
 *   runs once when the end is read
 */
private final class ResponseStream(reader: ByteReader, limit: Option[Long], onEnd: () => Unit) extends InputStream {
  private var received = 0L
  private var ended    = false

  override def read(): Int = {
    val single = new Array[Byte](1)
    if (read(single, 0, 1) < 0) -1 else single(0) & 0xff
  }

  override def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
    val count = reader.read(buffer, offset, length)
    if (count > 0) {
      received += count
      limit.filter(received > _).foreach(most => throw new StreamMaxLengthExceededException(most))
    } else if (count < 0 && !ended) {
      ended = true
      onEnd()
    }
    count
  }
}

private object ResponseStream {

  /** Bytes read at once when a body is skipped. */
  val BufferSize: Int = 8192
}
