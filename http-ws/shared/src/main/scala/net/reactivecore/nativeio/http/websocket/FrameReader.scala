package net.reactivecore.nativeio.http.websocket

import java.io.EOFException

import net.reactivecore.nativeio.ByteReader

/**
 * Reads frames from `source` and checks their header. A failure within a frame leaves the reader unusable.
 *
 * @param masked
 *   whether received frames are masked: those from a client are, those from a server are not
 * @param maxFrame
 *   most bytes of a payload
 */
private[websocket] final class FrameReader(source: ByteReader, masked: Boolean, maxFrame: Int) {
  import Frame._
  import FrameReader.BufferSize

  // The bytes from `position` until `end` are received, but not read
  private val buffer   = new Array[Byte](BufferSize)
  private var position = 0
  private var end      = 0

  /**
   * Reads the next frame, blocking until it arrives.
   *
   * @return
   *   the frame, unmasked; `None` when the connection ends before it
   * @throws WebSocketProtocolException
   *   when the frame breaks the protocol, or its payload is longer than `maxFrame`
   * @throws java.io.EOFException
   *   when the connection ends within the frame
   */
  def read(): Option[Frame] = {
    if (position == end && !fill()) None else Some(readFrame())
  }

  private def readFrame(): Frame = {
    val first   = nextByte()
    val second  = nextByte()
    val fin     = (first & FinBit) != 0
    val opcode  = first & OpcodeBits
    if ((first & ReservedBits) != 0) {
      throw new WebSocketProtocolException(CloseCode.ProtocolError, "Reserved bits are set")
    }
    if (!Opcode.isKnown(opcode)) {
      throw new WebSocketProtocolException(CloseCode.ProtocolError, s"Unknown opcode $opcode")
    }
    if (((second & MaskBit) != 0) != masked) {
      val expected = if (masked) "masked" else "unmasked"
      throw new WebSocketProtocolException(CloseCode.ProtocolError, s"A frame is not $expected")
    }
    val length  = payloadLength(second & LengthBits)
    if (Opcode.isControl(opcode) && (!fin || length > MaxControlPayload)) {
      throw new WebSocketProtocolException(CloseCode.ProtocolError, "Fragmented or long control frame")
    }
    if (length > maxFrame) {
      throw new WebSocketProtocolException(CloseCode.TooBig, s"Frame longer than $maxFrame bytes")
    }
    val key     = if (masked) readFully(MaskKeySize) else Array.emptyByteArray
    val payload = readFully(length.toInt)
    if (masked) {
      payload.indices.foreach(i => payload(i) = (payload(i) ^ key(i % MaskKeySize)).toByte)
    }
    Frame(fin, opcode, payload)
  }

  /** Reads the extended payload length that `code`, the 7-bit length of the header, announces. */
  private def payloadLength(code: Int): Long = {
    val length = code match {
      case Length16 => readNumber(Length16Bytes)
      case Length64 => readNumber(Length64Bytes)
      case short    => short.toLong
    }
    if (length < 0) {
      throw new WebSocketProtocolException(CloseCode.ProtocolError, "Payload length with the highest bit set")
    }
    length
  }

  private def readNumber(bytes: Int): Long = {
    (1 to bytes).foldLeft(0L)((number, _) => (number << java.lang.Byte.SIZE) | nextByte())
  }

  private def nextByte(): Int = {
    ensureBuffered()
    val byte = buffer(position) & 0xff
    position += 1
    byte
  }

  private def readFully(count: Int): Array[Byte] = {
    val result = new Array[Byte](count)
    var done   = 0
    while (done < count) {
      if (position == end && count - done >= buffer.length) {
        val read = source.read(result, done, count - done)
        if (read < 0) {
          throw new EOFException("Connection ended within a frame")
        }
        done += read
      } else {
        ensureBuffered()
        val taken = math.min(end - position, count - done)
        System.arraycopy(buffer, position, result, done, taken)
        position += taken
        done += taken
      }
    }
    result
  }

  private def ensureBuffered(): Unit = {
    if (position == end && !fill()) {
      throw new EOFException("Connection ended within a frame")
    }
  }

  /** Reads into the empty buffer; returns `false` at the end of the connection. */
  private def fill(): Boolean = {
    val read = source.read(buffer, 0, buffer.length)
    position = 0
    end = math.max(read, 0)
    read >= 0
  }
}

private object FrameReader {

  /** Size of the receive buffer. */
  val BufferSize: Int = 8192
}
