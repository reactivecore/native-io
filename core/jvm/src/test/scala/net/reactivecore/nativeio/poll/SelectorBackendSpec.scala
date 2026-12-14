package net.reactivecore.nativeio.poll

import net.reactivecore.nativeio.Fork

class SelectorBackendSpec extends munit.FunSuite {
  test("a failure ends waiting for a release, before and after it") {
    val backend = new SelectorBackend()
    val waiting = new Fork(backend.awaitRelease())
    waiting.awaitParked()
    backend.failed()
    waiting.join().toTry.get
    new Fork(backend.awaitRelease()).join().toTry.get
  }
}
