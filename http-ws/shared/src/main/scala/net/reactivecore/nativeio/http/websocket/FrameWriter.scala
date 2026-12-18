package net.reactivecore.nativeio.http.websocket

import net.reactivecore.nativeio.ByteWriter
import net.reactivecore.nativeio.http.StrongRandom

/**
 * Writes frames to `target`, each with one write. Not thread-safe.
 *
 * @param masked
 *   whether frames are masked, as those of a client are
 */
private[websocket] final class FrameWriter(target: ByteWriter, masked: Boolean) {
  import Frame._

  // Strong random bytes for masking keys; those before `keysUsed` are used
  private var keys     = Array.emptyByteArray
  private var keysUsed = 0

  /** Writes `frame`, masked with a new random key if `masked`. */
  def write(frame: Frame): Unit = {
    val payload       = frame.payload
    val length        = payload.length
    val (code, extra) = {
      if (length > MaxLength16) (Length64, Length64Bytes)
      else if (length > MaxLength7) (Length16, Length16Bytes)
      else (length, 0)
    }
    val key           = if (masked) randomKey() else Array.emptyByteArray
    val header        = BaseHeaderBytes + extra + key.length
    val bytes         = new Array[Byte](header + length)
    bytes(0) = ((if (frame.fin) FinBit else 0) | frame.opcode).toByte
    bytes(1) = ((if (masked) MaskBit else 0) | code).toByte
    (0 until extra).foreach { i =>
      bytes(BaseHeaderBytes + i) = (length.toLong >>> (java.lang.Byte.SIZE * (extra - 1 - i))).toByte
    }
    System.arraycopy(key, 0, bytes, BaseHeaderBytes + extra, key.length)
    payload.indices.foreach { i =>
      bytes(header + i) = if (masked) (payload(i) ^ key(i % MaskKeySize)).toByte else payload(i)
    }
    target.write(bytes, 0, bytes.length)
  }

  private def randomKey(): Array[Byte] = {
    if (keysUsed == keys.length) {
      keys = StrongRandom.bytes(FrameWriter.KeyBlockBytes)
      keysUsed = 0
    }
    keysUsed += MaskKeySize
    keys.slice(keysUsed - MaskKeySize, keysUsed)
  }
}

private object FrameWriter {

  /** Bytes of strong randomness fetched at once for masking keys. */
  val KeyBlockBytes: Int = 4096
}
