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
   * Connects to the first of `addresses` that accepts.
   *
   * @throws IOException
   *   when no address accepts: the last failure, with the earlier ones suppressed
   * @throws SocketTimeoutException
   *   when `deadline` has passed, with the earlier failures suppressed
   */
  def connectFirst(
      addresses: List[InetAddress],
      port: Int,
      options: ConnectionOptions,
      deadline: Option[Deadline] = None
  ): TcpConnection = {
    attempt(addresses, port, options, deadline, failures = Nil)
  }

  @tailrec
  private def attempt(
      addresses: List[InetAddress],
      port: Int,
      options: ConnectionOptions,
      deadline: Option[Deadline],
      failures: List[IOException]
  ): TcpConnection = {
    addresses match {
      case Nil             => throw combined(failures, port)
      case address :: rest =>
        val result =
          try {
            Deadlines.check(deadline)
            Right(TcpPlatform.connect(new InetSocketAddress(address, port), options, deadline))
          } catch {
            case e: IOException => Left(e)
          }
        result match {
          case Right(connection)                     => connection
          case Left(failure: SocketTimeoutException) => throw combined(failure :: failures, port)
          case Left(failure)                         => attempt(rest, port, options, deadline, failure :: failures)
        }
    }
  }

  private def combined(failures: List[IOException], port: Int): IOException = {
    failures match {
      case Nil             => new IOException(s"No address to connect to on port $port")
      case last :: earlier =>
        earlier.reverse.foreach(last.addSuppressed)
        last
    }
  }
}
