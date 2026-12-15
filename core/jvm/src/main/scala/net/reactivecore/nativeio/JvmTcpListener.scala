package net.reactivecore.nativeio

import java.io.IOException
import java.net.InetSocketAddress
import java.nio.channels.ServerSocketChannel

import scala.annotation.tailrec
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.poll.Interest

private[nativeio] final class JvmTcpListener(channel: ServerSocketChannel, options: ConnectionOptions)
    extends TcpListener {

  val localAddress: InetSocketAddress = channel.getLocalAddress.asInstanceOf[InetSocketAddress]

  /** Accepts the next connection; skips one whose setup fails, such as one the client already reset. */
  @tailrec
  def accept(deadline: Option[Deadline]): TcpConnection = {
    TcpPlatform.checkUsable(channel, deadline)
    var accepted   = channel.accept()
    while (accepted == null) {
      TcpPlatform.poller.await(channel, Interest.Read, deadline)
      accepted = channel.accept()
    }
    val connection =
      try {
        accepted.configureBlocking(false)
        TcpPlatform.configure(accepted, options)
        Some(new JvmTcpConnection(accepted))
      } catch {
        case _: IOException =>
          accepted.close()
          None
      }
    connection match {
      case Some(connection) => connection
      case None             => accept(deadline)
    }
  }

  def close(): Unit = TcpPlatform.closeAndAwaitRelease(channel)
}
