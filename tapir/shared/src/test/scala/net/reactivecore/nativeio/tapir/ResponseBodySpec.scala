package net.reactivecore.nativeio.tapir

import java.io.{IOException, InputStream}

import sttp.model.Header

import net.reactivecore.nativeio.http.BodyWriter

class ResponseBodySpec extends munit.FunSuite {

  test("keeps a failure of the copy when closing the stream fails too") {
    val stream  = new InputStream {
      override def read(): Int   = throw new IOException("read")
      override def close(): Unit = throw new IOException("close")
    }
    val failure = intercept[IOException](ResponseBody.of(stream, None).write(UnusedWriter))
    assertEquals(failure.getMessage, "read")
    assertEquals(failure.getSuppressed.map(_.getMessage).toList, List("close"))
  }

  test("keeps a failure of writing when the listener fails too") {
    val body     = ResponseBody(None, _ => throw new IOException("write"))
    val listened = TapirBodyListener.onComplete(body)(_ => throw new IllegalStateException("listener"))
    val failure  = intercept[IOException](listened.write(UnusedWriter))
    assertEquals(failure.getMessage, "write")
    assertEquals(failure.getSuppressed.map(_.getMessage).toList, List("listener"))
  }

  /** A writer the tests never reach. */
  private object UnusedWriter extends BodyWriter {
    def write(buffer: Array[Byte], offset: Int, length: Int): Unit = fail("unexpected write")
    def flush(): Unit                                              = fail("unexpected flush")
    def finish(trailers: Seq[Header]): Unit                        = fail("unexpected finish")
  }
}
