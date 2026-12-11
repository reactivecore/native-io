package net.reactivecore.nativeio

import java.net.InetSocketAddress
import java.nio.channels.ServerSocketChannel

import net.reactivecore.nativeio.poll.Interest

private[nativeio] final class JvmTcpListener(channel: ServerSocketChannel, options: ConnectionOptions)
    extends TcpListener {

  val localAddress: InetSocketAddress = channel.getLocalAddress.asInstanceOf[InetSocketAddress]

  def accept(): TcpConnection = {
    var accepted = channel.accept()
    while (accepted == null) {
      TcpPlatform.poller.await(channel, Interest.Read)
      accepted = channel.accept()
    }
    try {
      accepted.configureBlocking(false)
      TcpPlatform.configure(accepted, options)
      new JvmTcpConnection(accepted)
    } catch {
      case e: Throwable =>
        accepted.close()
        throw e
    }
  }

  def close(): Unit = TcpPlatform.close(channel)
}
