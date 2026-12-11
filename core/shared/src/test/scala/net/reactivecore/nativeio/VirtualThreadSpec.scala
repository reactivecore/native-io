package net.reactivecore.nativeio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.locks.LockSupport

class VirtualThreadSpec extends munit.FunSuite {

  test("many virtual threads park at once and resume on unpark") {
    val count   = 10000
    val parked  = new CountDownLatch(count)
    val threads = (0 until count).map { _ =>
      Thread.ofVirtual().start { () =>
        parked.countDown()
        LockSupport.park()
      }
    }
    parked.await()
    threads.foreach(LockSupport.unpark)
    threads.foreach(_.join())
    assert(threads.forall(_.isVirtual))
  }
}
