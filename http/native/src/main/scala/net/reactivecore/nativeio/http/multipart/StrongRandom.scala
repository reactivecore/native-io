package net.reactivecore.nativeio.http.multipart

import java.io.{DataInputStream, FileInputStream}
import scala.util.Using

/** Bytes from a cryptographically strong random generator. */
private[multipart] object StrongRandom {

  /** The random device of the operating system. */
  private val Device = "/dev/urandom"

  /** Returns `count` random bytes. */
  def bytes(count: Int): Array[Byte] = {
    val result = new Array[Byte](count)
    Using.resource(new DataInputStream(new FileInputStream(Device)))(_.readFully(result))
    result
  }
}
