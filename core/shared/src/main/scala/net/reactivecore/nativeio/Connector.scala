package net.reactivecore.nativeio

import java.io.IOException
import java.net.{InetAddress, InetSocketAddress}
import scala.annotation.tailrec

/** Opens TCP connections to host names. */
private[nativeio] object Connector {

  def connect(host: String, port: Int, options: ConnectOptions): TcpConnection = {
    connectFirst(Resolver.default.resolve(host).toList, port, options)
  }

  /**
   * Connects to the first of `addresses` that accepts.
   *
   * @throws IOException
   *   when no address accepts: the last failure, with the earlier ones suppressed
   */
  def connectFirst(addresses: List[InetAddress], port: Int, options: ConnectOptions): TcpConnection = {
    attempt(addresses, port, options, failures = Nil)
  }

  @tailrec
  private def attempt(
      addresses: List[InetAddress],
      port: Int,
      options: ConnectOptions,
      failures: List[IOException]
  ): TcpConnection = {
    addresses match {
      case Nil             => throw combined(failures, port)
      case address :: rest =>
        val result =
          try {
            Right(TcpPlatform.connect(new InetSocketAddress(address, port), options.connection))
          } catch {
            case e: IOException => Left(e)
          }
        result match {
          case Right(connection) => connection
          case Left(failure)     => attempt(rest, port, options, failure :: failures)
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
