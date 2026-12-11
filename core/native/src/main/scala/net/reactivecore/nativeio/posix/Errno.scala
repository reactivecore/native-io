package net.reactivecore.nativeio.posix

import java.io.IOException
import java.net.{BindException, ConnectException}

import scala.scalanative.libc.{errno => libcErrno, string}
import scala.scalanative.posix.errno.{EADDRINUSE, EAGAIN, ECONNREFUSED, EWOULDBLOCK}
import scala.scalanative.unsafe.fromCString

/** Turns failed system calls into exceptions. */
private[nativeio] object Errno {

  /** Returns `result`, or throws the exception for the current `errno` when it is negative. */
  def check(result: Int, operation: String): Int = {
    if (result < 0) throw exception(operation, libcErrno.errno) else result
  }

  /** Returns the current `errno`. */
  def current: Int = libcErrno.errno

  def exception(operation: String, code: Int): IOException = {
    val message = s"$operation: ${fromCString(string.strerror(code))}"
    if (code == EADDRINUSE) {
      new BindException(message)
    } else if (code == ECONNREFUSED) {
      new ConnectException(message)
    } else {
      new IOException(message)
    }
  }

  def wouldBlock(code: Int): Boolean = code == EAGAIN || code == EWOULDBLOCK
}
