package net.reactivecore.nativeio.http.server

import java.util.concurrent.ConcurrentHashMap

/** Remembers the exceptions that calls through it threw. */
private[server] final class FailureRecorder {
  private val thrown = ConcurrentHashMap.newKeySet[Throwable]()

  /** Runs `call`; records and rethrows what it throws. */
  def record[A](call: => A): A = {
    try {
      call
    } catch {
      case e: Throwable =>
        thrown.add(e)
        throw e
    }
  }

  /** Whether `failure` was thrown by a recorded call. */
  def threw(failure: Throwable): Boolean = thrown.contains(failure)
}
