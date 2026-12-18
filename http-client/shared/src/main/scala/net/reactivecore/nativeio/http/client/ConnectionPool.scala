package net.reactivecore.nativeio.http.client

import java.util.concurrent.locks.ReentrantLock
import scala.annotation.tailrec
import scala.concurrent.duration.Deadline

import net.reactivecore.nativeio.Deadlines

/** Keeps the connections of an [[HttpClient]] within its limits. Thread-safe. */
private[client] final class ConnectionPool(options: HttpClientOptions) extends AutoCloseable {
  private val lock    = new ReentrantLock()
  private val changed = lock.newCondition()

  // Guarded by lock; together, these are the connections that count for the limits
  private var idle       = List.empty[PooledConnection] // The one used last comes first
  private var borrowed   = Set.empty[PooledConnection]
  private var connecting = List.empty[Origin]

  // Guarded by lock
  private var closed = false

  /**
   * Returns a connection to `origin`, an idle one if possible, and waits while the limits are reached. It has to be
   * released.
   *
   * @param deadline
   *   limits the wait and connecting, and becomes the deadline of the connection
   * @param fresh
   *   whether to open a new connection, closing the idle ones to `origin`
   * @throws java.net.SocketTimeoutException
   *   when `deadline` passes
   * @throws IllegalStateException
   *   when the pool is closed
   */
  def acquire(origin: Origin, deadline: Option[Deadline], fresh: Boolean): PooledConnection = {
    lock.lockInterruptibly()
    val existing   =
      try {
        claim(origin, deadline, fresh)
      } finally {
        lock.unlock()
      }
    val connection = existing.getOrElse(open(origin, deadline))
    connection.setDeadline(deadline)
    connection
  }

  /** Takes a connection back: keeps it for the next request if it can take one, and closes it otherwise. */
  def release(connection: PooledConnection): Unit = {
    locked {
      borrowed -= connection
      if (!closed && connection.isReusable) {
        connection.markIdle()
        idle ::= connection
      } else {
        connection.close()
      }
      changed.signalAll()
    }
  }

  /** Closes all connections; later calls of `acquire` fail, and running ones at the latest once they are connected. */
  def close(): Unit = {
    locked {
      closed = true
      (idle ++ borrowed).foreach(_.close())
      idle = Nil
      changed.signalAll()
    }
  }

  /** Takes an idle connection to `origin`, or returns `None` after reserving the place of a new one. */
  @tailrec
  private def claim(origin: Origin, deadline: Option[Deadline], fresh: Boolean): Option[PooledConnection] = {
    checkOpen()
    Deadlines.check(deadline)
    closeIdle { connection =>
      connection.idleTime >= options.idleTimeout ||
      connection.origin == origin && (fresh || !connection.isReusable)
    }
    idle.find(_.origin == origin) match {
      case Some(connection)                            => Some(borrow(connection))
      case None if hasRoomAtHost(origin) && makeRoom() =>
        connecting ::= origin
        None
      case None                                        =>
        awaitChange(deadline)
        claim(origin, deadline, fresh)
    }
  }

  private def borrow(connection: PooledConnection): PooledConnection = {
    idle = idle.filterNot(_ eq connection)
    borrowed += connection
    connection
  }

  private def hasRoomAtHost(origin: Origin): Boolean = {
    val open = (idle ++ borrowed).map(_.origin) ++ connecting
    open.count(_ == origin) < options.maxConnectionsPerHost
  }

  /** Returns whether one more connection may be opened, after closing the one idle for the longest time if needed. */
  private def makeRoom(): Boolean = {
    if (openCount >= options.maxConnections) {
      idle.lastOption.foreach(longestIdle => closeIdle(_ eq longestIdle))
    }
    openCount < options.maxConnections
  }

  private def openCount: Int = idle.size + borrowed.size + connecting.size

  private def closeIdle(condition: PooledConnection => Boolean): Unit = {
    val (unwanted, kept) = idle.partition(condition)
    idle = kept
    unwanted.foreach(_.close())
  }

  private def awaitChange(deadline: Option[Deadline]): Unit = {
    deadline match {
      case Some(limit) => changed.awaitNanos(limit.timeLeft.toNanos): Unit
      case None        => changed.await()
    }
  }

  /** Opens a connection in its reserved place, and gives up the place when that fails. */
  private def open(origin: Origin, deadline: Option[Deadline]): PooledConnection = {
    var opened = Option.empty[PooledConnection]
    try {
      opened = Some(PooledConnection.open(origin, deadline, options))
    } finally {
      locked {
        connecting = connecting.diff(List(origin))
        borrowed ++= opened
        changed.signalAll()
      }
    }
    opened.filter(_ => isOpen).getOrElse {
      opened.foreach(release)
      throw closedException()
    }
  }

  private def isOpen: Boolean = locked(!closed)

  private def checkOpen(): Unit = {
    if (closed) {
      throw closedException()
    }
  }

  private def closedException(): IllegalStateException = new IllegalStateException("The client is closed")

  private def locked[A](body: => A): A = {
    lock.lock()
    try {
      body
    } finally {
      lock.unlock()
    }
  }
}
