package net.reactivecore.nativeio.poll

import scala.scalanative.libc.stdlib
import scala.scalanative.linux.epoll._
import scala.scalanative.posix.errno.{EINTR, ENOENT}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

import net.reactivecore.nativeio.posix.Errno

/** Notifies readiness of file descriptors through epoll. */
private[nativeio] final class EpollBackend extends PollBackend[Int] {
  private val epoll     = Errno.check(epoll_create1(EPOLL_CLOEXEC), "epoll_create1")
  private val eventSize = scalanative_epoll_event_size()
  private val events    = stdlib.malloc(eventSize * NativePolling.MaxEvents.toUSize)

  def arm(handle: Int, read: Boolean, write: Boolean): Unit = {
    val flags = EPOLLONESHOT | (if (read) EPOLLIN | EPOLLRDHUP else 0) | (if (write) EPOLLOUT else 0)
    val event = stackalloc[Byte](eventSize)
    scalanative_epoll_event_set(event, 0, flags.toUInt, handle.toULong)
    if (epoll_ctl(epoll, EPOLL_CTL_MOD, handle, event) < 0) {
      if (Errno.current != ENOENT) {
        throw Errno.exception("epoll_ctl", Errno.current)
      }
      Errno.check(epoll_ctl(epoll, EPOLL_CTL_ADD, handle, event), "epoll_ctl")
    }
  }

  def poll(ready: (Int, Boolean, Boolean) => Unit): Unit = {
    val count  = epoll_wait(epoll, events, NativePolling.MaxEvents, -1)
    if (count < 0 && Errno.current != EINTR) {
      throw Errno.exception("epoll_wait", Errno.current)
    }
    val flags  = stackalloc[CUnsignedInt]()
    val handle = stackalloc[CUnsignedLongLong]()
    for (i <- 0 until count) {
      scalanative_epoll_event_get(events, i, flags, handle)
      val raised = (!flags).toInt
      ready(
        (!handle).toInt,
        (raised & (EPOLLIN | EPOLLRDHUP | EPOLLERR | EPOLLHUP)) != 0,
        (raised & (EPOLLOUT | EPOLLERR | EPOLLHUP)) != 0
      )
    }
  }
}
