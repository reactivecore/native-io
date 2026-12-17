package net.reactivecore.nativeio.posix

import java.nio.channels.ClosedChannelException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}

import scala.concurrent.duration.Deadline
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.unistd

import net.reactivecore.nativeio.Deadlines
import net.reactivecore.nativeio.poll.{Interest, Poller}

/** A file descriptor shared by concurrent operations; the operating system releases it after the last one ends. */
private[nativeio] final class Descriptor(val fd: Int, poller: Poller[Int]) {
  private val users    = new AtomicInteger(0)
  private val closed   = new AtomicBoolean(false)
  private val released = new AtomicBoolean(false)

  // Has a permit once the operating system released the descriptor
  private val freed = new Semaphore(0)

  /**
   * Runs a system call until it succeeds, parking while it would block.
   *
   * @param interest
   *   the readiness to await while the call would block
   * @param operation
   *   names the call in exceptions
   * @param deadline
   *   ends the waiting
   * @param retry
   *   accepts the error codes after which the call is repeated at once
   * @param call
   *   runs the system call on the descriptor; a negative result is a failure
   * @return
   *   the first non-negative result
   * @throws java.net.SocketTimeoutException
   *   when `deadline` has passed, also before the first call
   * @throws java.io.IOException
   *   when the call fails with another error code
   */
  def retrying(
      interest: Interest,
      operation: String,
      deadline: Option[Deadline],
      retry: Int => Boolean = _ == EINTR
  )(call: Int => Long): Long = {
    use { fd =>
      Deadlines.check(deadline)
      var result = call(fd)
      while (result < 0) {
        val code = Errno.current
        if (Errno.wouldBlock(code)) {
          poller.await(fd, interest, deadline)
        } else if (!retry(code)) {
          throw Errno.exception(operation, code)
        }
        result = call(fd)
      }
      result
    }
  }

  /**
   * Runs `body` with the descriptor, which stays open meanwhile.
   *
   * @throws java.nio.channels.ClosedChannelException
   *   when the descriptor is closed
   */
  def use[A](body: Int => A): A = {
    users.incrementAndGet()
    try {
      if (closed.get) {
        throw new ClosedChannelException()
      }
      body(fd)
    } finally {
      if (users.decrementAndGet() == 0 && closed.get) {
        release()
      }
    }
  }

  /** Closes the descriptor and waits for its release, without regard to interrupts; they stay set. */
  def closeAndAwaitRelease(): Unit = {
    close()
    freed.acquireUninterruptibly()
    freed.release()
  }

  /** Closes the descriptor; operations waiting on it get an `AsynchronousCloseException`. */
  def close(): Unit = {
    users.incrementAndGet()
    try {
      if (closed.compareAndSet(false, true)) {
        poller.closing(fd)
      }
    } finally {
      if (users.decrementAndGet() == 0 && closed.get) {
        release()
      }
    }
  }

  private def release(): Unit = {
    if (released.compareAndSet(false, true)) {
      try {
        poller.closed(fd)
        unistd.close(fd)
      } finally {
        freed.release()
      }
    }
  }
}
