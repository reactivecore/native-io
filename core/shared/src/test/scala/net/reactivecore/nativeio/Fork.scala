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

  /** Waits until the thread is blocked. */
  def awaitParked(): Unit = {
    while (thread.getState != Thread.State.WAITING) {
      Thread.sleep(1)
    }
  }
}

object Fork {

  /** Longest wait for a fork in a test. */
  val TimeoutMillis: Long = 10000
}
