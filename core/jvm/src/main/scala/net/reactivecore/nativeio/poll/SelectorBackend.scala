package net.reactivecore.nativeio.poll

import java.nio.channels.{
  CancelledKeyException,
  ClosedChannelException,
  SelectableChannel,
  SelectionKey,
  Selector,
  SocketChannel
}
import java.util.concurrent.{ConcurrentLinkedQueue, Semaphore}
import scala.collection.mutable.ArrayBuffer

/** Notifies readiness of channels through a `java.nio` selector. */
private[nativeio] final class SelectorBackend extends PollBackend[SelectableChannel] {
  import SelectorBackend._

  private val selector = Selector.open()
  private val selected = ArrayBuffer.empty[SelectionKey]

  // Each gets a permit after a selection that began after it was added
  private val releases = new ConcurrentLinkedQueue[Semaphore]()

  def arm(handle: SelectableChannel, read: Boolean, write: Boolean): Unit = {
    val ops = (if (read) handle.validOps() & ReadOps else 0) | (if (write) writeOps(handle) else 0)
    try {
      handle.keyFor(selector) match {
        case null => handle.register(selector, ops)
        case key  => key.interestOps(ops)
      }
    } catch {
      case _: CancelledKeyException => throw new ClosedChannelException()
    }
    selector.wakeup()
  }

  def poll(ready: (SelectableChannel, Boolean, Boolean) => Unit): Unit = {
    val waiting = takeReleases()
    if (waiting.isEmpty) {
      selector.select(key => selected += key)
    } else {
      try {
        selector.selectNow(key => selected += key)
      } finally {
        waiting.foreach(_.release())
      }
    }
    selected.foreach { key =>
      try {
        val ops = key.readyOps()
        key.interestOps(0)
        ready(key.channel(), (ops & ReadOps) != 0, (ops & WriteOps) != 0)
      } catch {
        case _: CancelledKeyException => ()
      }
    }
    selected.clear()
  }

  /** Wakes the selector, which then releases the sockets of closed channels. */
  override def released(handle: SelectableChannel): Unit = selector.wakeup()

  /** Waits until the sockets of all channels closed before are released; keeps interrupts set. */
  def awaitRelease(): Unit = {
    val release = new Semaphore(0)
    releases.add(release)
    selector.wakeup()
    if (selector.isOpen) {
      release.acquireUninterruptibly()
    }
  }

  override def failed(): Unit = {
    try {
      selector.close()
    } finally {
      takeReleases().foreach(_.release())
    }
  }

  private def takeReleases(): List[Semaphore] = {
    Iterator.continually(releases.poll()).takeWhile(_ != null).toList
  }

  /** Returns the interest for writability: `OP_CONNECT` while a connection is pending, else `OP_WRITE`. */
  private def writeOps(handle: SelectableChannel): Int = handle match {
    case socket: SocketChannel if socket.isConnectionPending => SelectionKey.OP_CONNECT
    case _                                                   => handle.validOps() & SelectionKey.OP_WRITE
  }
}

private object SelectorBackend {
  private val ReadOps  = SelectionKey.OP_READ | SelectionKey.OP_ACCEPT
  private val WriteOps = SelectionKey.OP_WRITE | SelectionKey.OP_CONNECT
}
