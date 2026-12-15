package net.reactivecore.nativeio.poll

import java.io.IOException
import java.nio.channels.AsynchronousCloseException
import java.util.concurrent.locks.LockSupport
import scala.collection.mutable
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.Deadlines

/**
 * Parks threads until a handle is ready and wakes them from one poller thread.
 *
 * A wakeup does not guarantee readiness: the caller retries its operation and awaits again.
 */
private[nativeio] final class Poller[H](backend: PollBackend[H], name: String) {
  private val lock                      = new Object
  private val handles                   = mutable.HashMap.empty[H, Slots]
  private var failure: Throwable | Null = null

  Thread.ofPlatform().daemon().name(name).start(() => run())

  /**
   * Parks the current thread until `handle` may be ready for `interest`; several threads may await the same.
   *
   * @throws InterruptedException
   *   when the thread is interrupted
   * @throws java.net.SocketTimeoutException
   *   when `deadline` passes before
   * @throws java.nio.channels.AsynchronousCloseException
   *   when the handle is closed meanwhile
   */
  def await(handle: H, interest: Interest, deadline: Option[Deadline]): Unit = {
    val waiter = register(handle, interest)
    while (waiter.outcome == Outcome.Pending) {
      deadline match {
        case Some(deadline) => LockSupport.parkNanos(this, deadline.timeLeft.toNanos)
        case None           => LockSupport.park(this)
      }
      if (Thread.interrupted()) {
        cancel(handle, waiter)
        throw new InterruptedException()
      }
      if (waiter.outcome == Outcome.Pending && Deadlines.passed(deadline)) {
        cancel(handle, waiter)
        throw Deadlines.expired()
      }
    }
    waiter.outcome match {
      case Outcome.Closed => throw new AsynchronousCloseException()
      case Outcome.Failed => throw new IOException("Poller failed", lock.synchronized(failure))
      case _              => ()
    }
  }

  /** Wakes the waiters of `handle` with `AsynchronousCloseException` and refuses new ones until `closed`. */
  def closing(handle: H): Unit = lock.synchronized {
    val slots = handles.getOrElseUpdate(handle, new Slots())
    slots.closing = true
    slots.waiters.foreach(finish(_, Outcome.Closed))
    slots.clear()
  }

  /** Forgets `handle` once the operating system releases it, or right before. */
  def closed(handle: H): Unit = {
    lock.synchronized {
      handles.remove(handle)
    }
    backend.released(handle)
  }

  private def register(handle: H, interest: Interest): Waiter = lock.synchronized {
    if (failure != null) {
      throw new IOException("Poller failed", failure)
    }
    val slots  = handles.getOrElseUpdate(handle, new Slots())
    if (slots.closing) {
      throw new AsynchronousCloseException()
    }
    val waiter = new Waiter(Thread.currentThread())
    slots(interest) = waiter :: slots(interest)
    try {
      arm(handle, slots)
    } catch {
      case e: Throwable =>
        slots(interest) = slots(interest).filterNot(_ eq waiter)
        dropIfIdle(handle, slots)
        throw e
    }
    waiter
  }

  private def cancel(handle: H, waiter: Waiter): Unit = lock.synchronized {
    handles.get(handle).foreach { slots =>
      Interest.values.foreach { interest =>
        slots(interest) = slots(interest).filterNot(_ eq waiter)
      }
      dropIfIdle(handle, slots)
    }
  }

  private def run(): Unit = {
    try {
      while (true) {
        backend.poll(ready)
      }
    } catch {
      case e: Throwable =>
        lock.synchronized {
          failure = e
          handles.values.foreach { slots =>
            slots.waiters.foreach(finish(_, Outcome.Failed))
            slots.clear()
          }
        }
        backend.failed()
    }
  }

  private def ready(handle: H, readable: Boolean, writable: Boolean): Unit = lock.synchronized {
    handles.get(handle).foreach { slots =>
      if (readable) {
        wake(slots, Interest.Read)
      }
      if (writable) {
        wake(slots, Interest.Write)
      }
      if (slots.waiters.nonEmpty) {
        try {
          arm(handle, slots)
        } catch {
          case _: IOException =>
            slots.waiters.foreach(finish(_, Outcome.Ready))
            slots.clear()
        }
      }
      dropIfIdle(handle, slots)
    }
  }

  private def wake(slots: Slots, interest: Interest): Unit = {
    slots(interest).foreach(finish(_, Outcome.Ready))
    slots(interest) = Nil
  }

  private def arm(handle: H, slots: Slots): Unit = {
    backend.arm(handle, read = slots.read.nonEmpty, write = slots.write.nonEmpty)
  }

  private def dropIfIdle(handle: H, slots: Slots): Unit = {
    if (slots.waiters.isEmpty && !slots.closing) {
      handles.remove(handle)
    }
  }

  private def finish(waiter: Waiter, outcome: Outcome): Unit = {
    waiter.outcome = outcome
    LockSupport.unpark(waiter.thread)
  }
}

/** The readiness a thread awaits. */
private[nativeio] enum Interest {
  case Read, Write
}

private enum Outcome {
  case Pending, Ready, Closed, Failed
}

private final class Waiter(val thread: Thread) {
  @volatile var outcome: Outcome = Outcome.Pending
}

private final class Slots {
  var read: List[Waiter]  = Nil
  var write: List[Waiter] = Nil
  var closing: Boolean    = false

  def apply(interest: Interest): List[Waiter] = interest match {
    case Interest.Read  => read
    case Interest.Write => write
  }

  def update(interest: Interest, waiters: List[Waiter]): Unit = interest match {
    case Interest.Read  => read = waiters
    case Interest.Write => write = waiters
  }

  def waiters: List[Waiter] = read ++ write

  def clear(): Unit = {
    read = Nil
    write = Nil
  }
}
