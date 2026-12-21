package net.reactivecore.nativeio

import scala.concurrent.duration._

import munit.EventuallyOptions

/** Settings of munit's `eventually` in tests. */
object Eventually {

  /** Time between two attempts. */
  private val Pause: FiniteDuration = 1.milli

  /** Retries a failed assertion for at least `Fork.TimeoutMillis`. */
  implicit val Options: EventuallyOptions = EventuallyOptions((Fork.TimeoutMillis / Pause.toMillis).toInt, Pause)
}
