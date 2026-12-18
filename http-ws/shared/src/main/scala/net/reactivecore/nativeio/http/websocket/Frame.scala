package net.reactivecore.nativeio.http.websocket

/**
 * A WebSocket frame as it is on the wire, without masking.
 *
 * @param fin
 *   whether this is the last frame of a message
 * @param opcode
 *   the kind of frame, one of [[Opcode]]
 * @param payload
 *   the application data
 */
private[websocket] final case class Frame(fin: Boolean, opcode: Int, payload: Array[Byte])

/** The layout of a frame header, RFC 6455, section 5.2. */
private[websocket] object Frame {

  /** Bytes of a header without extended length and masking key. */
  val BaseHeaderBytes: Int = 2

  /** Most bytes in the payload of a control frame. */
  val MaxControlPayload: Int = 125

  /** Bytes of a masking key. */
  val MaskKeySize: Int = 4

  /** Most bytes of a payload with a 7-bit length. */
  val MaxLength7: Int = 125

  /** The 7-bit length that announces a 16-bit one. */
  val Length16: Int = 126

  /** The 7-bit length that announces a 64-bit one. */
  val Length64: Int = 127

  /** Most bytes of a payload with a 16-bit length. */
  val MaxLength16: Int = 0xffff

  /** Bytes of a 16-bit length. */
  val Length16Bytes: Int = 2

  /** Bytes of a 64-bit length. */
  val Length64Bytes: Int = 8

  // Bits of the first header byte
  val FinBit: Int       = 0x80
  val ReservedBits: Int = 0x70
  val OpcodeBits: Int   = 0x0f

  // Bits of the second header byte
  val MaskBit: Int    = 0x80
  val LengthBits: Int = 0x7f
}

/** The opcodes of RFC 6455, section 5.2. */
private[websocket] object Opcode {
  val Continuation: Int = 0x0
  val Text: Int         = 0x1
  val Binary: Int       = 0x2
  val Close: Int        = 0x8
  val Ping: Int         = 0x9
  val Pong: Int         = 0xa

  /** Whether `opcode` is one of a control frame. */
  def isControl(opcode: Int): Boolean = (opcode & 0x8) != 0

  /** Whether `opcode` is defined. */
  def isKnown(opcode: Int): Boolean = Set(Continuation, Text, Binary, Close, Ping, Pong).contains(opcode)
}

/** The close codes of RFC 6455, section 7.4.1, that this library uses. */
private[websocket] object CloseCode {
  val Normal: Int         = 1000
  val GoingAway: Int      = 1001
  val ProtocolError: Int  = 1002
  val NoStatus: Int       = 1005
  val InvalidPayload: Int = 1007
  val TooBig: Int         = 1009

  /** Bytes of a close code in a close frame. */
  val Bytes: Int = 2

  /** Whether a peer may send `code` in a close frame: the defined codes, and those of applications and libraries. */
  def isValid(code: Int): Boolean = {
    (code >= 1000 && code <= 1003) || (code >= 1007 && code <= 1011) || (code >= 3000 && code <= 4999)
  }
}
