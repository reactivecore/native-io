package net.reactivecore.nativeio

import java.net.{InetSocketAddress, StandardSocketOptions}
import java.nio.channels.{NetworkChannel, SelectableChannel, ServerSocketChannel}

import net.reactivecore.nativeio.poll.{Poller, SelectorBackend}

private[nativeio] object TcpPlatform {

  lazy val poller: Poller[SelectableChannel] = new Poller(new SelectorBackend(), "nativeio-poller")

  def bind(host: String, port: Int, options: ListenOptions): TcpListener = {
    val channel = ServerSocketChannel.open()
    try {
      channel.configureBlocking(false)
      channel.setOption(StandardSocketOptions.SO_REUSEADDR, Boolean.box(options.reuseAddress))
      options.connection.receiveBufferSize.foreach { size =>
        channel.setOption(StandardSocketOptions.SO_RCVBUF, Int.box(size))
      }
      channel.bind(new InetSocketAddress(host, port), options.backlog)
      new JvmTcpListener(channel, options.connection)
    } catch {
      case e: Throwable =>
        channel.close()
        throw e
    }
  }

  def configure(channel: NetworkChannel, options: ConnectionOptions): Unit = {
    channel.setOption(StandardSocketOptions.TCP_NODELAY, Boolean.box(options.tcpNoDelay))
    options.sendBufferSize.foreach(size => channel.setOption(StandardSocketOptions.SO_SNDBUF, Int.box(size)))
    options.receiveBufferSize.foreach(size => channel.setOption(StandardSocketOptions.SO_RCVBUF, Int.box(size)))
  }

  /** Closes `channel`, waking its blocked operations. */
  def close(channel: SelectableChannel): Unit = {
    poller.closing(channel)
    try {
      channel.close()
    } finally {
      poller.closed(channel)
    }
  }
}
