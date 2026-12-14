package net.reactivecore.nativeio.posix

import java.io.IOException
import java.net.{BindException, ConnectException, NoRouteToHostException, SocketException}

import scala.scalanative.libc.{errno => libcErrno, string}
import scala.scalanative.posix.errno.{EADDRINUSE, EAGAIN, ECONNREFUSED, EHOSTUNREACH, ETIMEDOUT, EWOULDBLOCK}
import scala.scalanative.unsafe.fromCString

/** Turns failed system calls into exceptions. */
private[nativeio] object Errno {

  /**
   * Returns `result` unless it is negative.
   *
   * @throws IOException
   *   for the current `errno` when `result` is negative
   */
  def check(result: Int, operation: String): Int = {
    if (result < 0) throw exception(operation, libcErrno.errno) else result
  }

  /** Returns the current `errno`. */
  def current: Int = libcErrno.errno

  def exception(operation: String, code: Int): IOException = {
    val message = s"$operation: ${fromCString(string.strerror(code))}"
    if (code == EADDRINUSE) new BindException(message) else new IOException(message)
  }

  /**
   * Returns the exception for a failed connect.
   *
   * @return
   *   a `ConnectException` when refused or timed out, a `NoRouteToHostException` when the host is unreachable,
   *   otherwise a `SocketException`
   */
  def connectException(operation: String, code: Int): IOException = {
    val message = s"$operation: ${fromCString(string.strerror(code))}"
    if (code == ECONNREFUSED || code == ETIMEDOUT) {
      new ConnectException(message)
    } else if (code == EHOSTUNREACH) {
      new NoRouteToHostException(message)
    } else {
      new SocketException(message)
    }
  }

  def wouldBlock(code: Int): Boolean = code == EAGAIN || code == EWOULDBLOCK
}
