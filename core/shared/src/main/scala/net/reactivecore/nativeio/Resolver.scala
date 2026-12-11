package net.reactivecore.nativeio

import java.net.InetAddress
import java.util.concurrent.{ExecutionException, LinkedBlockingQueue, ThreadPoolExecutor, TimeUnit}

/**
 * Resolves host names on a small pool of platform threads while the caller parks.
 *
 * An interrupt abandons the lookup: a queued one is dropped, a running one ends on its own and its result is lost.
 */
private[nativeio] final class Resolver(lookup: String => Array[InetAddress]) {
  private val pool = {
    val executor = new ThreadPoolExecutor(
      Resolver.MaxConcurrentLookups,
      Resolver.MaxConcurrentLookups,
      Resolver.IdleSeconds,
      TimeUnit.SECONDS,
      new LinkedBlockingQueue[Runnable](),
      Thread.ofPlatform().daemon().name("nativeio-resolver-", 0).factory()
    )
    executor.allowCoreThreadTimeOut(true)
    executor
  }

  /**
   * Returns the addresses of `host`, blocking until the lookup ends.
   *
   * Throws `UnknownHostException` when `host` does not resolve and `InterruptedException` when the thread is
   * interrupted.
   */
  def resolve(host: String): Seq[InetAddress] = {
    val task = pool.submit(() => lookup(host))
    try {
      task.get().toSeq
    } catch {
      case e: InterruptedException =>
        task.cancel(false)
        throw e
      case e: ExecutionException   =>
        throw e.getCause
    }
  }
}

private[nativeio] object Resolver {

  /** Most lookups that run at once; further ones wait in a queue. */
  val MaxConcurrentLookups: Int = 4

  /** Seconds an idle lookup thread lives. */
  val IdleSeconds: Long = 60

  /** Resolves with the operating system's resolver. */
  lazy val default: Resolver = new Resolver(host => InetAddress.getAllByName(host))
}
