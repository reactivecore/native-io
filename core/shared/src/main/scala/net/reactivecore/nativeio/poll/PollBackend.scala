package net.reactivecore.nativeio.poll

/** Readiness notification of the operating system for one `Poller`. */
private[nativeio] trait PollBackend[H] {

  /** Arms a one-shot notification for the given interests of `handle`; an interest left out may still be reported. */
  def arm(handle: H, read: Boolean, write: Boolean): Unit

  /** Waits for notifications and reports each to `ready`; called by the poller thread only. */
  def poll(ready: (H, Boolean, Boolean) => Unit): Unit

  /** Lets go of `handle`, which is closed or about to be. */
  def released(handle: H): Unit = ()
}
