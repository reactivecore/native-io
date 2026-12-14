package net.reactivecore.nativeio

import java.net.{InetSocketAddress, SocketException, StandardSocketOptions, UnknownHostException}
import java.nio.channels.{
  ClosedChannelException,
  NetworkChannel,
  SelectableChannel,
  ServerSocketChannel,
  SocketChannel,
  UnsupportedAddressTypeException
}
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.poll.{Interest, Poller, SelectorBackend}

private[nativeio] object TcpPlatform {

  private lazy val backend = new SelectorBackend()

  lazy val poller: Poller[SelectableChannel] = new Poller(backend, "nativeio-poller")

  def bind(host: String, port: Int, options: ListenOptions): TcpListener = {
    val channel = ServerSocketChannel.open()
    try {
      channel.configureBlocking(false)
      channel.setOption(StandardSocketOptions.SO_REUSEADDR, Boolean.box(options.reuseAddress))
      options.connection.receiveBufferSize.foreach { size =>
        channel.setOption(StandardSocketOptions.SO_RCVBUF, Int.box(size))
      }
      val address = new InetSocketAddress(host, port)
      if (address.isUnresolved) {
        throw new UnknownHostException(host)
      }
      channel.bind(address, options.backlog)
      new JvmTcpListener(channel, options.connection)
    } catch {
      case e: Throwable =>
        channel.close()
        throw e
    }
  }

  def connect(address: InetSocketAddress, options: ConnectionOptions, deadline: Option[Deadline]): TcpConnection = {
    val channel = SocketChannel.open()
    try {
      channel.configureBlocking(false)
      configure(channel, options)
      if (!channel.connect(address)) {
        while (!channel.finishConnect()) {
          poller.await(channel, Interest.Write, deadline)
        }
      }
      new JvmTcpConnection(channel)
    } catch {
      case e: Throwable =>
        close(channel)
        throw connectFailure(e, address)
    }
  }

  /** Returns `failure` as an `IOException` when the address cannot be used, else unchanged. */
  private def connectFailure(failure: Throwable, address: InetSocketAddress): Throwable = failure match {
    case _: UnsupportedAddressTypeException =>
      val unsupported = new SocketException(s"connect $address: Address family not supported")
      unsupported.initCause(failure)
      unsupported
    case other                              => other
  }

  def configure(channel: NetworkChannel, options: ConnectionOptions): Unit = {
    channel.setOption(StandardSocketOptions.TCP_NODELAY, Boolean.box(options.tcpNoDelay))
    channel.setOption(StandardSocketOptions.SO_KEEPALIVE, Boolean.box(options.keepAlive))
    options.sendBufferSize.foreach(size => channel.setOption(StandardSocketOptions.SO_SNDBUF, Int.box(size)))
    options.receiveBufferSize.foreach(size => channel.setOption(StandardSocketOptions.SO_RCVBUF, Int.box(size)))
  }

  /**
   * Checks whether an operation on `channel` may begin.
   *
   * @throws java.nio.channels.ClosedChannelException
   *   when `channel` is closed
   * @throws java.net.SocketTimeoutException
   *   when `deadline` has passed
   */
  def checkUsable(channel: SelectableChannel, deadline: Option[Deadline]): Unit = {
    if (!channel.isOpen) {
      throw new ClosedChannelException()
    }
    Deadlines.check(deadline)
  }

  /** Closes `channel` like `close` and waits for the release of its socket, without regard to interrupts. */
  def closeAndAwaitRelease(channel: SelectableChannel): Unit = {
    close(channel)
    backend.awaitRelease()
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
