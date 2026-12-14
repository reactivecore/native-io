package net.reactivecore.nativeio.tls

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import javax.net.ssl.{SSLEngine, SSLEngineResult, SSLException}
import javax.net.ssl.SSLEngineResult.{HandshakeStatus, Status}
import scala.annotation.tailrec

import net.reactivecore.nativeio.TlsException

/** A TLS engine on `SSLEngine`. */
private[nativeio] final class JavaTlsEngine(engine: SSLEngine) extends TlsEngine {
  import JavaTlsEngine._

  /** Encrypted bytes of the peer, ready to be read. */
  private var input = ByteBuffer.allocate(0)

  /** Decrypted bytes, ready to be read. */
  private var plain = ByteBuffer.allocate(0)

  private val output = new ByteArrayOutputStream()

  translated(engine.beginHandshake())

  @tailrec
  def handshake(): Boolean = {
    engine.getHandshakeStatus match {
      case HandshakeStatus.FINISHED | HandshakeStatus.NOT_HANDSHAKING =>
        true
      case HandshakeStatus.NEED_TASK                                  =>
        runTasks()
        handshake()
      case HandshakeStatus.NEED_WRAP                                  =>
        wrap(ByteBuffer.allocate(0))
        handshake()
      case _                                                          =>
        unwrap().getStatus match {
          case Status.BUFFER_UNDERFLOW => false
          case Status.CLOSED           => throw new TlsException("The peer closed the connection during the TLS handshake")
          case _                       => handshake()
        }
    }
  }

  def receive(buffer: Array[Byte], length: Int): Unit = {
    val joined = ByteBuffer.allocate(input.remaining + length)
    joined.put(input).put(buffer, 0, length).flip()
    input = joined
  }

  @tailrec
  def decrypt(buffer: Array[Byte], offset: Int, length: Int): Int = {
    if (plain.hasRemaining) {
      val count = math.min(length, plain.remaining)
      plain.get(buffer, offset, count)
      count
    } else {
      val result = unwrap()
      result.getStatus match {
        case Status.BUFFER_UNDERFLOW => 0
        case Status.CLOSED           => -1
        case _                       =>
          respond(result.getHandshakeStatus)
          decrypt(buffer, offset, length)
      }
    }
  }

  def encrypt(buffer: Array[Byte], offset: Int, length: Int): Unit = {
    val source = ByteBuffer.wrap(buffer, offset, length)
    while (source.hasRemaining) {
      val before = (source.remaining, output.size)
      wrap(source)
      if ((source.remaining, output.size) == before) {
        throw new TlsException(s"The TLS connection cannot send: ${engine.getHandshakeStatus}")
      }
    }
  }

  def closeOutput(): Unit = {
    engine.closeOutbound()
    while (!engine.isOutboundDone) {
      wrap(ByteBuffer.allocate(0))
    }
  }

  def takeOutput(): Array[Byte] = {
    val bytes = output.toByteArray
    output.reset()
    bytes
  }

  def release(): Unit = ()

  /** Answers a message that came in between data: a key update with TLS 1.3, a renegotiation before. */
  private def respond(status: HandshakeStatus): Unit = {
    if (status != HandshakeStatus.NOT_HANDSHAKING && status != HandshakeStatus.FINISHED) {
      if (engine.getSession.getProtocol != "TLSv1.3") {
        throw TlsEngine.renegotiationRefused()
      }
      status match {
        case HandshakeStatus.NEED_TASK => runTasks()
        case HandshakeStatus.NEED_WRAP => wrap(ByteBuffer.allocate(0))
        case _                         => ()
      }
      if (output.size > MaxWaitingOutput) {
        throw new TlsException("The peer asked for too many TLS key updates")
      }
    }
  }

  private def runTasks(): Unit = Iterator.continually(engine.getDelegatedTask).takeWhile(_ != null).foreach(_.run())

  /** Encrypts bytes of `source` or a message of the engine into the output. */
  private def wrap(source: ByteBuffer): Unit = {
    val target = ByteBuffer.allocate(engine.getSession.getPacketBufferSize)
    val result = translated(engine.wrap(source, target))
    output.write(target.array, 0, target.position())
    if (result.getStatus == Status.BUFFER_OVERFLOW) {
      throw new TlsException("The TLS connection cannot send: the record is too large")
    }
  }

  /** Decrypts the next record of the input into `plain`. */
  private def unwrap(): SSLEngineResult = {
    val target = ByteBuffer.allocate(engine.getSession.getApplicationBufferSize)
    val result = translated(engine.unwrap(input, target))
    if (result.getStatus == Status.BUFFER_OVERFLOW) {
      throw new TlsException("The peer sent a TLS record that is too large")
    }
    plain = target.flip()
    result
  }

  private def translated[A](body: => A): A = {
    try {
      body
    } catch {
      case e: SSLException =>
        wrapAlert()
        throw new TlsException(s"TLS failed: ${e.getMessage}", e)
    }
  }

  /** Adds the alert of a failed engine to the output, if it has one. */
  private def wrapAlert(): Unit = {
    val target = ByteBuffer.allocate(engine.getSession.getPacketBufferSize)
    try {
      engine.wrap(ByteBuffer.allocate(0), target)
    } catch {
      case _: SSLException => ()
    }
    output.write(target.array, 0, target.position())
  }
}

private object JavaTlsEngine {

  /** Most bytes of answers that wait for the next write. */
  private val MaxWaitingOutput = 16 * 1024
}
