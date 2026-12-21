package net.reactivecore.nativeio

import java.io.IOException
import java.net.{InetAddress, InetSocketAddress, SocketTimeoutException}
import scala.annotation.tailrec
import scala.concurrent.duration.Deadline

/** Opens TCP connections to host names. */
private[nativeio] object Connector {

  def connect(host: String, port: Int, options: ConnectOptions): TcpConnection = {
    val deadline = options.timeout.map(_.fromNow)
    connectFirst(Resolver.default.resolve(host, deadline).toList, port, options.connection, deadline)
  }

  /**
   * Connects to the first of `addresses` that accepts. Each address gets an equal share of the time left until
   * `deadline`; one that does not answer within it is passed over.
   *
   * @throws IOException
   *   when no address accepts: the last failure, with the earlier ones suppressed
   * @throws SocketTimeoutException
   *   when `deadline` has passed, with the earlier failures suppressed
   */
  def connectFirst(
      addresses: List[InetAddress],
      port: Int,
      options: TcpOptions,
      deadline: Option[Deadline] = None
  ): TcpConnection = {
    attempt(addresses, port, options, deadline, failures = Nil)
  }

  @tailrec
  private def attempt(
      addresses: List[InetAddress],
      port: Int,
      options: TcpOptions,
      deadline: Option[Deadline],
      failures: List[IOException]
  ): TcpConnection = {
    addresses match {
      case Nil             => throw combined(failures, port)
      case address :: rest =>
        val result =
          try {
            Deadlines.check(deadline)
            val ownDeadline = deadline.map(share(_, addresses.size))
            Right(TcpPlatform.connect(new InetSocketAddress(address, port), options, ownDeadline))
          } catch {
            case e: IOException => Left(e)
          }
        result match {
          case Right(connection)                                                   => connection
          case Left(failure: SocketTimeoutException) if Deadlines.passed(deadline) =>
            throw combined(failure :: failures, port)
          case Left(failure)                                                       =>
            attempt(rest, port, options, deadline, failure :: failures)
        }
    }
  }

  /** Returns the deadline of one of `count` addresses that share the time left until `deadline`. */
  private def share(deadline: Deadline, count: Int): Deadline = Deadline.now + deadline.timeLeft / count

  private def combined(failures: List[IOException], port: Int): IOException = {
    failures match {
      case Nil             => new IOException(s"No address to connect to on port $port")
      case last :: earlier =>
        earlier.reverse.foreach(last.addSuppressed)
        last
    }
  }
}
