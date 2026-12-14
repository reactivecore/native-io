package net.reactivecore.nativeio.posix

import java.net.InetSocketAddress

import scala.scalanative.posix.sys.socket.{sockaddr, sockaddr_storage, socklen_t}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/**
 * Holds a socket address for system calls, in garbage-collected memory that a thread may hold while it parks.
 */
private[nativeio] final class AddressBuffer {
  private val storage = new Array[Byte](sizeof[sockaddr_storage].toInt)
  private val length  = new Array[Int](1)

  /**
   * Runs `call` with the buffer and its capacity; `call` writes an address into it, as `accept`, `getsockname` and
   * `getpeername` do.
   */
  def runWithBuffer(call: (Ptr[sockaddr], Ptr[socklen_t]) => CInt): CInt = {
    length(0) = storage.length
    call(pointer, length.at(0).asInstanceOf[Ptr[socklen_t]])
  }

  /** Decodes the address in the buffer. */
  def decode(): InetSocketAddress = SocketAddresses.decode(pointer.asInstanceOf[Ptr[sockaddr_storage]])

  /** Stores `address` for `runWithAddress`. */
  def store(address: InetSocketAddress): Unit = {
    java.util.Arrays.fill(storage, 0.toByte)
    length(0) = SocketAddresses.encode(address, pointer.asInstanceOf[Ptr[sockaddr_storage]])
  }

  /** Runs `call` with the stored address and its length; `call` reads the address, as `connect` and `bind` do. */
  def runWithAddress(call: (Ptr[sockaddr], socklen_t) => CInt): CInt = call(pointer, length(0).toUInt)

  private def pointer: Ptr[sockaddr] = storage.at(0).asInstanceOf[Ptr[sockaddr]]
}
