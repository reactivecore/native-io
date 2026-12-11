package net.reactivecore.nativeio

/** Runs `body` in a virtual thread. */
final class Fork[A](body: => A) {
  @volatile private var result: Option[Either[Throwable, A]] = None

  val thread: Thread = Thread.ofVirtual().start { () =>
    result = Some(
      try {
        Right(body)
      } catch {
        case e: Throwable => Left(e)
      }
    )
  }

  /** Waits for the result; fails when the thread does not finish within `Fork.TimeoutMillis`. */
  def join(): Either[Throwable, A] = {
    thread.join(Fork.TimeoutMillis)
    result.getOrElse(throw new AssertionError(s"Fork did not finish within ${Fork.TimeoutMillis} ms"))
  }

  /** Waits until the thread is blocked; fails when it ends or does not block within `Fork.TimeoutMillis`. */
  def awaitParked(): Unit = {
    val deadline = System.currentTimeMillis() + Fork.TimeoutMillis
    while (thread.getState != Thread.State.WAITING) {
      if (!thread.isAlive) {
        throw new AssertionError(s"Fork ended instead of blocking: $result")
      }
      if (System.currentTimeMillis() > deadline) {
        throw new AssertionError(s"Fork did not block within ${Fork.TimeoutMillis} ms")
      }
      Thread.sleep(1)
    }
  }
}

object Fork {

  /** Longest wait for a fork in a test. */
  val TimeoutMillis: Long = 10000
}
