package net.reactivecore.nativeio.http.message

import java.io.EOFException

import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.{HttpLimits, MemoryConnection}

class RequestBodySpec extends munit.FunSuite {
  private var continues = 0

  override def beforeEach(context: BeforeEach): Unit = continues = 0

  test("asks for the body once, before the first read") {
    val body = requestBody("hello", expectsContinue = true)
    assertEquals(body.read(new Array[Byte](0), 0, 0), 0)
    assertEquals(continues, 0)
    assertEquals(new String(readAll(body)), "hello")
    assertEquals(continues, 1)
  }

  test("does not ask for a body nobody waits with, or for an empty one") {
    readAll(requestBody("hello", expectsContinue = false))
    readAll(requestBody("", expectsContinue = true))
    assertEquals(continues, 0)
  }

  test("refuses reads once it is abandoned") {
    val body = requestBody("hello", expectsContinue = true)
    body.abandonIfWaiting()
    intercept[IllegalStateException](body.read(new Array[Byte](1), 0, 1))
    assert(!body.isReadable)
    assert(!body.drain(100))
    assertEquals(continues, 0)
  }

  test("is not abandoned when the client does not wait") {
    val body = requestBody("hello", expectsContinue = false)
    body.abandonIfWaiting()
    assertEquals(new String(readAll(body)), "hello")
  }

  test("drains up to the limit") {
    assert(requestBody("hello", expectsContinue = false).drain(5))
    assert(!requestBody("hello", expectsContinue = false).drain(4))
    assert(requestBody("", expectsContinue = false).drain(0))
    assert(requestBody("x" * 20000, expectsContinue = false).drain(Int.MaxValue))
  }

  test("cannot be drained after a failure") {
    val body = requestBody("hell", expectsContinue = false, length = 5)
    intercept[EOFException](readAll(body))
    assert(!body.isReadable)
    assert(!body.drain(100))
  }

  private def requestBody(text: String, expectsContinue: Boolean): RequestBody = {
    requestBody(text, expectsContinue, text.length)
  }

  private def requestBody(text: String, expectsContinue: Boolean, length: Int): RequestBody = {
    val input = new MessageInput(new MemoryConnection(text))
    val body  = BodyReader(input, BodyLength.Fixed(length), HttpLimits())
    new RequestBody(body, expectsContinue, () => continues += 1)
  }
}
