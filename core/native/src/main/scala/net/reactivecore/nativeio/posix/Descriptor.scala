package net.reactivecore.nativeio.posix

import java.nio.channels.ClosedChannelException
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}

import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.unistd

import net.reactivecore.nativeio.poll.{Interest, Poller}

/** A file descriptor shared by concurrent operations; the operating system releases it after the last one ends. */
private[nativeio] final class Descriptor(val fd: Int, poller: Poller[Int]) {
  private val users    = new AtomicInteger(0)
  private val closed   = new AtomicBoolean(false)
  private val released = new AtomicBoolean(false)

  /**
   * Runs `call` until it returns a non-negative result, awaiting `interest` while it would block.
   *
   * Retries the error codes `retry` accepts and throws an `IOException` named after `operation` for the others.
   */
  def retrying(interest: Interest, operation: String, retry: Int => Boolean = _ == EINTR)(call: Int => Long): Long = {
    use { fd =>
      var result = call(fd)
      while (result < 0) {
        val code = Errno.current
        if (Errno.wouldBlock(code)) {
          poller.await(fd, interest)
        } else if (!retry(code)) {
          throw Errno.exception(operation, code)
        }
        result = call(fd)
      }
      result
    }
  }

  /** Runs `body` with the descriptor, which stays open meanwhile; throws `ClosedChannelException` once closed. */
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

  /** Closes the descriptor; operations waiting on it get an `AsynchronousCloseException`. */
  def close(): Unit = {
    if (closed.compareAndSet(false, true)) {
      poller.closing(fd)
      if (users.get == 0) {
        release()
      }
    }
  }

  private def release(): Unit = {
    if (released.compareAndSet(false, true)) {
      poller.closed(fd)
      unistd.close(fd)
    }
  }
}
