package net.reactivecore.nativeio.http.message

import sttp.model.Header

import net.reactivecore.nativeio.TestConnections.writeAll
import net.reactivecore.nativeio.http.MemoryConnection

class MessageBodyWriterSpec extends munit.FunSuite {
  test("writes plain bodies without trailers") {
    assertEquals(written(Some(BodyLength.Fixed(10)), "hello", "", "world"), "helloworld")
    assertEquals(written(Some(BodyLength.UntilEnd), "hello", "world"), "helloworld")
  }

  test("writes one chunk per non-empty part, then the trailers") {
    val large = "x" * 10000
    assertEquals(
      written(Some(BodyLength.Chunked), "hello", "", large),
      s"5\r\nhello\r\n2710\r\n$large\r\n0\r\nA: b\r\n\r\n"
    )
  }

  test("drops the body of a message without one") {
    assertEquals(written(None, "hello"), "")
  }

  test("refuses a body that differs from its length") {
    intercept[IllegalStateException](written(Some(BodyLength.Fixed(6)), "hello"))
    intercept[IllegalArgumentException](written(Some(BodyLength.Fixed(4)), "hello"))
  }

  test("finishes once and refuses writes afterwards") {
    var finished = 0
    val writer   = new MessageBodyWriter(new MessageOutput(new MemoryConnection()), None, () => finished += 1)
    writer.finish()
    writer.finish()
    assertEquals(finished, 1)
    intercept[IllegalStateException](writeAll(writer, "a".getBytes))
  }

  /** Returns what is sent for a body of `parts` with a trailer. */
  private def written(length: Option[BodyLength], parts: String*): String = {
    val connection = new MemoryConnection()
    val writer     = new MessageBodyWriter(new MessageOutput(connection), length, () => ())
    parts.foreach(part => writeAll(writer, part.getBytes))
    writer.finish(Seq(Header("A", "b")))
    connection.written
  }
}
