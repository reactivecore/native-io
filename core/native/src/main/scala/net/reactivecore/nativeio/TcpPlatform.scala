package net.reactivecore.nativeio

import java.net.{Inet4Address, InetSocketAddress}

import scala.concurrent.duration.Deadline
import scala.scalanative.posix.errno.{EINPROGRESS, EINTR, ENOTCONN}
import scala.scalanative.posix.netinet.in.{IPPROTO_IPV6, IPV6_V6ONLY}
import scala.scalanative.posix.netdbOps._
import scala.scalanative.posix.sys.socket.{
  AF_INET,
  AF_INET6,
  SOL_SOCKET,
  SO_ERROR,
  SO_RCVBUF,
  SO_REUSEADDR,
  bind => bindSocket,
  connect => connectSocket,
  getpeername,
  listen
}

import net.reactivecore.nativeio.poll.{Interest, NativePolling, Poller}
import net.reactivecore.nativeio.posix.{AddressBuffer, Descriptor, Errno, Sockets}

private[nativeio] object TcpPlatform {

  lazy val poller: Poller[Int] = new Poller(NativePolling.backend(), "nativeio-poller")

  def bind(host: String, port: Int, options: ListenOptions): TcpListener = {
    Sockets.withPassiveSocket(host, port) { (fd, address) =>
      Sockets.setOption(fd, level = SOL_SOCKET, name = SO_REUSEADDR, value = if (options.reuseAddress) 1 else 0)
      if (address.ai_family == AF_INET6) {
        Sockets.setOption(fd, level = IPPROTO_IPV6, name = IPV6_V6ONLY, value = 0)
      }
      options.connection.receiveBufferSize.foreach { size =>
        Sockets.setOption(fd, level = SOL_SOCKET, name = SO_RCVBUF, value = size)
      }
      Errno.check(bindSocket(fd, address.ai_addr, address.ai_addrlen), s"bind $host:$port")
      Errno.check(listen(fd, options.backlog), "listen")
      new NativeTcpListener(new Descriptor(fd, poller), options.connection)
    }
  }

  def connect(address: InetSocketAddress, options: ConnectionOptions, deadline: Option[Deadline]): TcpConnection = {
    val family     = if (address.getAddress.isInstanceOf[Inet4Address]) AF_INET else AF_INET6
    val descriptor = new Descriptor(Sockets.open(family), poller)
    try {
      Sockets.configure(descriptor.fd, options)
      descriptor.use { fd =>
        establish(fd, address, deadline)
      }
      new NativeTcpConnection(descriptor, address)
    } catch {
      case e: Throwable =>
        descriptor.close()
        throw e
    }
  }

  private def establish(fd: Int, address: InetSocketAddress, deadline: Option[Deadline]): Unit = {
    val target = new AddressBuffer()
    target.store(address)
    val result = target.runWithAddress { (pointer, length) =>
      connectSocket(fd, pointer, length)
    }
    if (result < 0) {
      val code = Errno.current
      if (code != EINPROGRESS && code != EINTR) {
        throw Errno.connectException(s"connect $address", code)
      }
      while (!connected(fd, address)) {
        poller.await(fd, Interest.Write, deadline)
      }
    }
  }

  /**
   * Returns whether a pending connection is established.
   *
   * @throws java.io.IOException
   *   when the connection failed
   */
  private def connected(fd: Int, address: InetSocketAddress): Boolean = {
    val error  = Sockets.getOption(fd, level = SOL_SOCKET, name = SO_ERROR)
    if (error != 0) {
      throw Errno.connectException(s"connect $address", error)
    }
    val result = new AddressBuffer().runWithBuffer { (pointer, length) =>
      getpeername(fd, pointer, length)
    }
    if (result == 0) {
      true
    } else {
      val code = Errno.current
      if (code != ENOTCONN) {
        throw Errno.connectException(s"connect $address", code)
      }
      false
    }
  }
}
