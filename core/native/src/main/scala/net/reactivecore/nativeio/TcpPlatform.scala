package net.reactivecore.nativeio

import scala.scalanative.posix.netinet.in.{IPPROTO_IPV6, IPV6_V6ONLY}
import scala.scalanative.posix.netdbOps._
import scala.scalanative.posix.sys.socket.{AF_INET6, SOL_SOCKET, SO_RCVBUF, SO_REUSEADDR, bind => bindSocket, listen}

import net.reactivecore.nativeio.poll.{NativePolling, Poller}
import net.reactivecore.nativeio.posix.{Descriptor, Errno, Sockets}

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
}
