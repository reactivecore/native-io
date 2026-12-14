package net.reactivecore.nativeio

import java.net.SocketTimeoutException
import scala.concurrent.duration.{Deadline, Duration}

/** Checks the deadlines of blocking operations; `None` never passes. */
private[nativeio] object Deadlines {

  /**
   * Ends an operation whose deadline has passed.
   *
   * @throws java.net.SocketTimeoutException
   *   when `deadline` has passed
   */
  def check(deadline: Option[Deadline]): Unit = {
    if (passed(deadline)) {
      throw expired()
    }
  }

  def passed(deadline: Option[Deadline]): Boolean = deadline.exists(_.timeLeft <= Duration.Zero)

  /** Returns the exception for a passed deadline. */
  def expired(): SocketTimeoutException = new SocketTimeoutException("The deadline has passed")
}
