package net.reactivecore.nativeio.http.websocket

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.ISO_8859_1

import net.reactivecore.nativeio.ByteWriter
import net.reactivecore.nativeio.http.MemoryConnection

/** Frames as the text of a [[MemoryConnection]], one character per byte. */
object Wire {

  /**
   * Returns frames as written to the connection.
   *
   * @param masked
   *   whether a client writes them; a server otherwise
   */
  def encode(masked: Boolean, frames: Frame*): String = {
    val output           = new ByteArrayOutputStream()
    val sink: ByteWriter = (buffer: Array[Byte], offset: Int, length: Int) => output.write(buffer, offset, length)
    val writer           = new FrameWriter(sink, masked)
    frames.foreach(writer.write)
    new String(output.toByteArray, ISO_8859_1)
  }

  /**
   * Reads all frames of a connection's text.
   *
   * @param masked
   *   whether a client wrote them; a server otherwise
   */
  def decode(masked: Boolean, text: String): Seq[Frame] = {
    val reader = new FrameReader(new MemoryConnection(text), masked, Int.MaxValue)
    Iterator.continually(reader.read()).takeWhile(_.isDefined).flatten.toSeq
  }

  /** Returns a frame in a form whose equality compares the payload. */
  def show(frame: Frame): (Boolean, Int, String) = (frame.fin, frame.opcode, new String(frame.payload, ISO_8859_1))

  /**
   * Returns a frame, by default the final one of its message.
   *
   * @param payload
   *   the payload, one character per byte
   */
  def frame(opcode: Int, payload: String, fin: Boolean = true): Frame = Frame(fin, opcode, payload.getBytes(ISO_8859_1))
}
