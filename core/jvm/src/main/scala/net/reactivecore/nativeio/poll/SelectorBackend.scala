package net.reactivecore.nativeio.poll

import java.nio.channels.{CancelledKeyException, ClosedChannelException, SelectableChannel, SelectionKey, Selector}
import scala.collection.mutable.ArrayBuffer

/** Notifies readiness of channels through a `java.nio` selector. */
private[nativeio] final class SelectorBackend extends PollBackend[SelectableChannel] {
  import SelectorBackend._

  private val selector = Selector.open()
  private val selected = ArrayBuffer.empty[SelectionKey]

  def arm(handle: SelectableChannel, read: Boolean, write: Boolean): Unit = {
    val ops = handle.validOps() & ((if (read) ReadOps else 0) | (if (write) WriteOps else 0))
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
    selector.select(key => selected += key)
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
}

private object SelectorBackend {
  private val ReadOps  = SelectionKey.OP_READ | SelectionKey.OP_ACCEPT
  private val WriteOps = SelectionKey.OP_WRITE
}
