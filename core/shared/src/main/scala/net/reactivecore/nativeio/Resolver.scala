package net.reactivecore.nativeio

import java.net.InetAddress
import java.util.concurrent.{ExecutionException, LinkedBlockingQueue, ThreadPoolExecutor, TimeUnit, TimeoutException}
import scala.concurrent.duration.Deadline

/**
 * Resolves host names on a small pool of platform threads while the caller parks.
 *
 * An interrupt or a passed deadline abandons the lookup: a queued one is dropped, a running one ends on its own and its
 * result is lost.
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
   * Looks up the addresses of a host, blocking until the lookup ends.
   *
   * @param host
   *   host name, or an IP address, which is parsed in the calling thread
   * @param deadline
   *   ends the waiting; `None` waits without a limit in time
   * @return
   *   the addresses in the order to try them
   * @throws java.net.UnknownHostException
   *   when `host` does not resolve
   * @throws java.net.SocketTimeoutException
   *   when `deadline` passes before
   * @throws InterruptedException
   *   when the thread is interrupted
   */
  def resolve(host: String, deadline: Option[Deadline] = None): Seq[InetAddress] = {
    if (Resolver.isIpLiteral(host)) {
      lookup(host).toSeq
    } else {
      lookupInPool(host, deadline)
    }
  }

  private def lookupInPool(host: String, deadline: Option[Deadline]): Seq[InetAddress] = {
    val task = pool.submit(() => lookup(host))
    try {
      val addresses = deadline match {
        case Some(deadline) => task.get(deadline.timeLeft.toNanos, TimeUnit.NANOSECONDS)
        case None           => task.get()
      }
      addresses.toSeq
    } catch {
      case e: InterruptedException =>
        task.cancel(false)
        throw e
      case _: TimeoutException     =>
        task.cancel(false)
        throw Deadlines.expired()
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

  /** A dotted-quad IPv4 address. */
  private val Ipv4Literal = """(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""".r

  /** Largest value of one part of an IPv4 address. */
  private val MaxOctet = 255

  /** An IPv6 address, optionally with brackets and a scope. */
  private val Ipv6Literal = """\[?[0-9a-fA-F:.]*:[0-9a-fA-F:.]*(%[0-9A-Za-z_.-]+)?\]?""".r

  /** Returns whether `host` is an IP address in text form, which resolves without a name lookup. */
  def isIpLiteral(host: String): Boolean = host match {
    case Ipv4Literal(a, b, c, d) => Seq(a, b, c, d).forall(_.toInt <= MaxOctet)
    case Ipv6Literal(_)          => true
    case _                       => false
  }
}
