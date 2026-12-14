package net.reactivecore.nativeio.poll

import scala.scalanative.bsd.kevent._
import scala.scalanative.libc.stdlib
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.posix.Errno

/** Notifies readiness of file descriptors through kqueue. */
private[nativeio] final class KqueueBackend extends PollBackend[Int] {
  private val queue     = Errno.check(kqueue(), "kqueue")
  private val eventSize = scalanative_kevent_size()
  private val events    = stdlib.malloc(eventSize * NativePolling.MaxEvents.toUSize)

  def arm(handle: Int, read: Boolean, write: Boolean): Unit = {
    // Scala Native 0.5.13 allocates only 2 bytes for `stackalloc[Byte](eventSize * 2.toUSize)`
    val size                   = eventSize * 2.toUSize
    val changes                = stackalloc[Byte](size)
    var count                  = 0
    def add(filter: Int): Unit = {
      val flags = (EV_ADD | EV_ONESHOT).toUShort
      scalanative_kevent_set(changes, count, handle.toUSize, filter.toShort, flags, 0.toUInt, 0, null)
      count += 1
    }
    if (read) {
      add(EVFILT_READ)
    }
    if (write) {
      add(EVFILT_WRITE)
    }
    Errno.check(kevent(queue, changes, count, null, 0, null), "kevent")
  }

  def poll(ready: (Int, Boolean, Boolean) => Unit): Unit = {
    val count  = kevent(queue, null, 0, events, NativePolling.MaxEvents, null)
    if (count < 0 && Errno.current != EINTR) {
      throw Errno.exception("kevent", Errno.current)
    }
    val ident  = stackalloc[CUnsignedLong]()
    val filter = stackalloc[CShort]()
    for (i <- 0 until count) {
      scalanative_kevent_get(events, i, ident, filter, null, null, null, null)
      ready((!ident).toInt, (!filter).toInt == EVFILT_READ, (!filter).toInt == EVFILT_WRITE)
    }
  }
}
