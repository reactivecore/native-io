package net.reactivecore.nativeio.posix

import java.net.{InetSocketAddress, UnknownHostException}

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.fcntl._
import scala.scalanative.posix.netdb._
import scala.scalanative.posix.netdbOps._
import scala.scalanative.posix.netinet.in.IPPROTO_TCP
import scala.scalanative.posix.netinet.tcp.TCP_NODELAY
import scala.scalanative.posix.sys.socket._
import scala.scalanative.posix.unistd
import scala.scalanative.unsafe._

import net.reactivecore.nativeio.ConnectionOptions

/** Creates and configures non-blocking TCP sockets. */
private[nativeio] object Sockets {

  /** `SO_NOSIGPIPE` of Apple's `sys/socket.h`. */
  private val AppleNoSigPipe = 0x1022

  /** Opens a socket for the first address `host` and `port` resolve to and passes it with that address to `body`. */
  def withPassiveSocket[A](host: String, port: Int)(body: (Int, Ptr[addrinfo]) => A): A = Zone {
    val hints  = stackalloc[addrinfo]()
    hints.ai_family = AF_UNSPEC
    hints.ai_socktype = SOCK_STREAM
    hints.ai_flags = AI_PASSIVE | AI_NUMERICSERV
    val result = stackalloc[Ptr[addrinfo]]()
    val code   = getaddrinfo(toCString(host), toCString(port.toString), hints, result)
    if (code != 0) {
      throw new UnknownHostException(s"$host: ${fromCString(gai_strerror(code))}")
    }
    try {
      val fd = open((!result).ai_family)
      try {
        body(fd, !result)
      } catch {
        case e: Throwable =>
          unistd.close(fd)
          throw e
      }
    } finally {
      freeaddrinfo(!result)
    }
  }

  /** Makes `fd` non-blocking, closed on `exec`, and free of `SIGPIPE` on writes to a closed peer. */
  def prepare(fd: Int): Unit = {
    val flags = Errno.check(fcntl(fd, F_GETFL, 0), "fcntl")
    Errno.check(fcntl(fd, F_SETFL, flags | O_NONBLOCK), "fcntl")
    Errno.check(fcntl(fd, F_SETFD, FD_CLOEXEC), "fcntl")
    if (LinktimeInfo.isApple) {
      setOption(fd, SOL_SOCKET, AppleNoSigPipe, 1)
    }
  }

  def configure(fd: Int, options: ConnectionOptions): Unit = {
    setOption(fd, IPPROTO_TCP, TCP_NODELAY, if (options.tcpNoDelay) 1 else 0)
    options.sendBufferSize.foreach(setOption(fd, SOL_SOCKET, SO_SNDBUF, _))
    options.receiveBufferSize.foreach(setOption(fd, SOL_SOCKET, SO_RCVBUF, _))
  }

  def setOption(fd: Int, level: Int, name: Int, value: Int): Unit = {
    val pointer = stackalloc[CInt]()
    !pointer = value
    Errno.check(setsockopt(fd, level, name, pointer, sizeof[CInt].toUInt), "setsockopt")
  }

  def localAddress(fd: Int): InetSocketAddress = {
    address("getsockname")((address, length) => getsockname(fd, address, length))
  }

  def remoteAddress(fd: Int): InetSocketAddress = {
    address("getpeername")((address, length) => getpeername(fd, address, length))
  }

  private def open(family: Int): Int = {
    val fd = Errno.check(socket(family, SOCK_STREAM, 0), "socket")
    try {
      prepare(fd)
    } catch {
      case e: Throwable =>
        unistd.close(fd)
        throw e
    }
    fd
  }

  private def address(operation: String)(query: (Ptr[sockaddr], Ptr[socklen_t]) => CInt): InetSocketAddress = {
    val storage = stackalloc[sockaddr_storage]()
    val length  = stackalloc[socklen_t]()
    !length = sizeof[sockaddr_storage].toUInt
    Errno.check(query(storage.asInstanceOf[Ptr[sockaddr]], length), operation)
    SocketAddresses.decode(storage)
  }
}
