package net.reactivecore.nativeio.http.message

import java.io.EOFException

import sttp.model.StatusCode

import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.{HttpException, HttpLimits, MemoryConnection}

class BodyReaderSpec extends munit.FunSuite {
  test("reads a body of fixed length, then one until the end of the connection") {
    MemoryConnection.cutEverywhere("hello, next") { connection =>
      val input = new MessageInput(connection)
      val fixed = BodyReader(input, BodyLength.Fixed(5), HttpLimits())
      assertEquals(new String(readAll(fixed)), "hello")
      val rest  = BodyReader(input, BodyLength.UntilEnd, HttpLimits())
      assertEquals(new String(readAll(rest)), ", next")
    }
  }

  test("knows the end of a fixed length without another read, else only by reading it") {
    val fixed = reader("hello", BodyLength.Fixed(5))
    fixed.read(new Array[Byte](5), 0, 5)
    assert(fixed.isFinished)
    val rest  = reader("hello", BodyLength.UntilEnd)
    rest.read(new Array[Byte](5), 0, 5)
    assert(!rest.isFinished)
    assertEquals(rest.read(new Array[Byte](5), 0, 5), -1)
    assert(rest.isFinished)
  }

  test("fails when the connection ends within a fixed length") {
    val body = reader("hell", BodyLength.Fixed(5))
    intercept[EOFException](readAll(body))
    assert(!body.isFinished)
  }

  test("refuses a body until the end beyond the limit") {
    val limits = HttpLimits(maxBodyBytes = Some(5))
    assertEquals(new String(readAll(reader("hello", BodyLength.UntilEnd, limits))), "hello")
    val status = intercept[HttpException](readAll(reader("hello!", BodyLength.UntilEnd, limits))).status
    assertEquals(status, StatusCode.PayloadTooLarge)
  }

  private def reader(text: String, length: BodyLength, limits: HttpLimits = HttpLimits()): BodyReader = {
    BodyReader(new MessageInput(new MemoryConnection(text)), length, limits)
  }
}
