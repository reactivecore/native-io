package net.reactivecore.nativeio.http.websocket

/** The SHA-1 hash of FIPS 180-4, which the WebSocket handshake needs. */
private[websocket] object Sha1 {

  /** Bytes of a block. */
  private val BlockBytes = 64

  /** Bytes of the message length at the end of the padding. */
  private val LengthBytes = 8

  /** Words of the message schedule. */
  private val ScheduleWords = 80

  /** The initial hash value. */
  private val Initial = Array(0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0)

  /** The round constants, one for each 20 rounds. */
  private val Constants = Array(0x5a827999, 0x6ed9eba1, 0x8f1bbcdc, 0xca62c1d6)

  /** Rounds that share a constant. */
  private val RoundsPerConstant = 20

  /** Returns the 20-byte hash of `message`. */
  def hash(message: Array[Byte]): Array[Byte] = {
    val state = Initial.clone()
    padded(message).grouped(BlockBytes).foreach(block => compress(state, block))
    state.flatMap(word => (3 to 0 by -1).map(shift => (word >>> (shift * java.lang.Byte.SIZE)).toByte))
  }

  /** Appends the bit 1, zeros, and the length in bits, up to a multiple of the block size. */
  private def padded(message: Array[Byte]): Array[Byte] = {
    val zeros  = Math.floorMod(BlockBytes - LengthBytes - 1 - message.length, BlockBytes)
    val bits   = message.length.toLong * java.lang.Byte.SIZE
    val length = (LengthBytes - 1 to 0 by -1).map(shift => (bits >>> (shift * java.lang.Byte.SIZE)).toByte)
    message ++ Array(0x80.toByte) ++ new Array[Byte](zeros) ++ length
  }

  private def compress(state: Array[Int], block: Array[Byte]): Unit = {
    val words = new Array[Int](ScheduleWords)
    (0 until BlockBytes / 4).foreach { i =>
      words(i) = (0 until 4).foldLeft(0)((word, j) => (word << java.lang.Byte.SIZE) | (block(4 * i + j) & 0xff))
    }
    (BlockBytes / 4 until ScheduleWords).foreach { i =>
      words(i) = Integer.rotateLeft(words(i - 3) ^ words(i - 8) ^ words(i - 14) ^ words(i - 16), 1)
    }
    var a     = state(0)
    var b     = state(1)
    var c     = state(2)
    var d     = state(3)
    var e     = state(4)
    (0 until ScheduleWords).foreach { i =>
      val mixed = (i / RoundsPerConstant) match {
        case 0 => (b & c) | (~b & d)
        case 2 => (b & c) | (b & d) | (c & d)
        case _ => b ^ c ^ d
      }
      val next  = Integer.rotateLeft(a, 5) + mixed + e + Constants(i / RoundsPerConstant) + words(i)
      e = d
      d = c
      c = Integer.rotateLeft(b, 30)
      b = a
      a = next
    }
    Seq(a, b, c, d, e).zipWithIndex.foreach { case (word, i) => state(i) += word }
  }
}
