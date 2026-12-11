package net.reactivecore.nativeio

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{CountDownLatch, TimeUnit}

class ResolverSpec extends munit.FunSuite {

  test("an interrupt ends a lookup that does not return") {
    val release  = new CountDownLatch(1)
    val resolver = new Resolver(_ => { release.await(); Array.empty })
    val blocked  = new Fork(resolver.resolve("example.org"))
    blocked.awaitParked()
    blocked.thread.interrupt()
    assert(blocked.join().left.exists(_.isInstanceOf[InterruptedException]))
    release.countDown()
  }

  test("an interrupt drops a lookup that waits for a free thread") {
    val release  = new CountDownLatch(1)
    val started  = new AtomicInteger(0)
    val resolver = new Resolver(_ => {
      started.incrementAndGet()
      release.await()
      Array(InetAddress.getLoopbackAddress)
    })
    val running  = (0 until Resolver.MaxConcurrentLookups).map(i => new Fork(resolver.resolve(s"running-$i")))
    running.foreach(_.awaitParked())
    awaitCount(started, Resolver.MaxConcurrentLookups)
    val queued   = new Fork(resolver.resolve("queued"))
    queued.awaitParked()
    queued.thread.interrupt()
    assert(queued.join().left.exists(_.isInstanceOf[InterruptedException]))
    release.countDown()
    running.foreach(fork => assertEquals(fork.join().toTry.get, Seq(InetAddress.getLoopbackAddress)))
    assertEquals(started.get, Resolver.MaxConcurrentLookups)
  }

  private def awaitCount(counter: AtomicInteger, expected: Int): Unit = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Fork.TimeoutMillis)
    while (counter.get < expected && System.nanoTime() < deadline) {
      Thread.sleep(1)
    }
    assertEquals(counter.get, expected)
  }
}
