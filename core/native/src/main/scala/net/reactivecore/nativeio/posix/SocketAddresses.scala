package net.reactivecore.nativeio.posix

import java.net.{Inet6Address, InetAddress, InetSocketAddress}

import scala.scalanative.posix.arpa.inet.ntohs
import scala.scalanative.posix.netinet.in.{sockaddr_in, sockaddr_in6}
import scala.scalanative.posix.netinet.inOps._
import scala.scalanative.posix.sys.socket.{AF_INET, sockaddr, sockaddr_storage, socklen_t}
import scala.scalanative.unsafe._

/**
 * Receives a socket address from system calls, in garbage-collected memory that a thread may hold while it parks.
 */
private[nativeio] final class AddressBuffer {
  private val storage = new Array[Byte](sizeof[sockaddr_storage].toInt)
  private val length  = new Array[Int](1)

  /** Calls `query` with the buffer and its capacity, as `accept`, `getsockname` and `getpeername` take them. */
  def receive(query: (Ptr[sockaddr], Ptr[socklen_t]) => CInt): CInt = {
    length(0) = storage.length
    query(storage.at(0).asInstanceOf[Ptr[sockaddr]], length.at(0).asInstanceOf[Ptr[socklen_t]])
  }

  /** Decodes the received address. */
  def decode(): InetSocketAddress = SocketAddresses.decode(storage.at(0).asInstanceOf[Ptr[sockaddr_storage]])
}

/** Decodes socket addresses of the operating system. */
private[nativeio] object SocketAddresses {

  /** First 12 bytes of an IPv4-mapped IPv6 address. */
  private val MappedPrefix: Array[Byte] = Array.fill[Byte](10)(0) ++ Array[Byte](-1, -1)

  /** Decodes an IPv4 or IPv6 address; an IPv4-mapped IPv6 address becomes an IPv4 address. */
  def decode(storage: Ptr[sockaddr_storage]): InetSocketAddress = {
    val in4 = storage.asInstanceOf[Ptr[sockaddr_in]]
    if (in4.sin_family.toInt == AF_INET) {
      val address = InetAddress.getByAddress(bytes(in4.at3.asInstanceOf[Ptr[Byte]], 4))
      new InetSocketAddress(address, port(in4.sin_port))
    } else {
      val in6     = storage.asInstanceOf[Ptr[sockaddr_in6]]
      val address = bytes(in6.at4.asInstanceOf[Ptr[Byte]], 16)
      new InetSocketAddress(inet6(address, in6.sin6_scope_id.toInt), port(in6.sin6_port))
    }
  }

  private def inet6(address: Array[Byte], scope: Int): InetAddress = {
    if (address.startsWith(MappedPrefix)) {
      InetAddress.getByAddress(address.drop(MappedPrefix.length))
    } else if (scope != 0) {
      Inet6Address.getByAddress(null, address, scope)
    } else {
      InetAddress.getByAddress(address)
    }
  }

  private def port(networkOrder: CUnsignedShort): Int = ntohs(networkOrder).toInt

  private def bytes(pointer: Ptr[Byte], count: Int): Array[Byte] = Array.tabulate(count)(pointer(_))
}
