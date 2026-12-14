package net.reactivecore.nativeio.posix

import java.net.{Inet4Address, Inet6Address, InetAddress, InetSocketAddress}

import scala.scalanative.posix.arpa.inet.{htons, ntohs}
import scala.scalanative.posix.netinet.in.{sockaddr_in, sockaddr_in6}
import scala.scalanative.posix.netinet.inOps._
import scala.scalanative.posix.sys.socket.{AF_INET, AF_INET6, sockaddr_storage}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Converts between socket addresses of the operating system and `InetSocketAddress`. */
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

  /**
   * Encodes an address for the operating system.
   *
   * @param storage
   *   takes the encoded address; zeroed before
   * @return
   *   the length of the encoded address
   */
  def encode(address: InetSocketAddress, storage: Ptr[sockaddr_storage]): Int = {
    val networkPort = htons(address.getPort.toUShort)
    address.getAddress match {
      case ipv4: Inet4Address =>
        val in4 = storage.asInstanceOf[Ptr[sockaddr_in]]
        in4.sin_len = sizeof[sockaddr_in].toUByte
        in4.sin_family = AF_INET.toUShort
        in4.sin_port = networkPort
        copy(ipv4.getAddress, in4.at3.asInstanceOf[Ptr[Byte]])
        sizeof[sockaddr_in].toInt
      case ipv6: Inet6Address =>
        val in6 = storage.asInstanceOf[Ptr[sockaddr_in6]]
        in6.sin6_len = sizeof[sockaddr_in6].toUByte
        in6.sin6_family = AF_INET6.toUShort
        in6.sin6_port = networkPort
        in6.sin6_scope_id = ipv6.getScopeId.toUInt
        copy(ipv6.getAddress, in6.at4.asInstanceOf[Ptr[Byte]])
        sizeof[sockaddr_in6].toInt
      case other              =>
        throw new IllegalArgumentException(s"Unsupported address: $other")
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

  private def copy(bytes: Array[Byte], pointer: Ptr[Byte]): Unit = {
    bytes.indices.foreach(i => pointer(i) = bytes(i))
  }
}
