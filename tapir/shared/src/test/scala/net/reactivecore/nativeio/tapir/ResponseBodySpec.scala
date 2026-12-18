package net.reactivecore.nativeio.tapir

import java.io.{IOException, InputStream}

import sttp.model.{Header, StatusCode}

import net.reactivecore.nativeio.Connection
import net.reactivecore.nativeio.http.{BodyWriter, ResponseHead}
import net.reactivecore.nativeio.http.server.ResponseSender

class ResponseBodySpec extends munit.FunSuite {
  private val ok = ResponseHead(StatusCode.Ok)

  test("keeps a failure of the copy when closing the stream fails too") {
    val stream  = new InputStream {
      override def read(): Int   = throw new IOException("read")
      override def close(): Unit = throw new IOException("close")
    }
    val failure = intercept[IOException](ResponseBody.of(RawContent(() => stream, None)).send(ok, UnusedSender))
    assertEquals(failure.getMessage, "read")
    assertEquals(failure.getSuppressed.map(_.getMessage).toList, List("close"))
  }

  test("keeps a failure of writing when the listener fails too") {
    val body     = ResponseBody((_, _) => throw new IOException("write"))
    val listened = TapirBodyListener.onComplete(body)(_ => throw new IllegalStateException("listener"))
    val failure  = intercept[IOException](listened.send(ok, UnusedSender))
    assertEquals(failure.getMessage, "write")
    assertEquals(failure.getSuppressed.map(_.getMessage).toList, List("listener"))
  }

  /** A sender whose streamed responses are never written to. */
  private object UnusedSender extends ResponseSender {
    def write(head: ResponseHead, body: Array[Byte]): Unit = fail("unexpected complete response")
    def start(head: ResponseHead): BodyWriter              = UnusedWriter
    def switchProtocols(head: ResponseHead): Connection    = fail("unexpected switch of protocols")
  }

  /** A writer the tests never reach. */
  private object UnusedWriter extends BodyWriter {
    def write(buffer: Array[Byte], offset: Int, length: Int): Unit = fail("unexpected write")
    def flush(): Unit                                              = fail("unexpected flush")
    def finish(trailers: Seq[Header]): Unit                        = fail("unexpected finish")
  }
}
