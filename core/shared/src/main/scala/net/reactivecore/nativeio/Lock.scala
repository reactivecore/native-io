package net.reactivecore.nativeio

import java.util.concurrent.locks.{Condition, ReentrantLock}
import scala.concurrent.duration.Deadline

/** A reentrant lock that runs code while it holds the lock. */
private[nativeio] opaque type Lock = ReentrantLock

private[nativeio] object Lock {

  /** Creates an unlocked lock. */
  def apply(): Lock = new ReentrantLock()

  extension (lock: Lock) {

    /** Runs `body` while holding the lock; waiting for the lock ignores interrupts. */
    def locked[A](body: => A): A = {
      lock.lock()
      try {
        body
      } finally {
        lock.unlock()
      }
    }

    /**
     * Runs `body` while holding the lock.
     *
     * @throws InterruptedException
     *   when the thread is interrupted while it waits for the lock
     */
    def lockedInterruptibly[A](body: => A): A = {
      lock.lockInterruptibly()
      try {
        body
      } finally {
        lock.unlock()
      }
    }

    /** Creates a signal that threads holding this lock wait for. */
    def newSignal(): Signal = lock.newCondition()
  }
}

/** A condition that threads holding a [[Lock]] wait for. */
private[nativeio] opaque type Signal = Condition

private[nativeio] object Signal {

  extension (signal: Signal) {

    /**
     * Releases the lock until the signal is sent or `deadline` passes, then takes the lock again. May return early.
     *
     * @param deadline
     *   ends the wait; `None` waits without limit
     * @throws InterruptedException
     *   when the thread is interrupted
     */
    def await(deadline: Option[Deadline]): Unit = {
      deadline match {
        case Some(limit) => signal.awaitNanos(limit.timeLeft.toNanos): Unit
        case None        => signal.await()
      }
    }

    /** Wakes all threads that wait for the signal. */
    def sendAll(): Unit = signal.signalAll()
  }
}
