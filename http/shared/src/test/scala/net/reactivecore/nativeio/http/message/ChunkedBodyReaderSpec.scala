package net.reactivecore.nativeio.http.message

import java.io.{EOFException, IOException}
import java.net.SocketTimeoutException

import sttp.model.StatusCode

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.{HttpException, HttpLimits, MemoryConnection}

class ChunkedBodyReaderSpec extends munit.FunSuite {
  private val chunked = "5\r\nhello\r\n00B;a=b;c\r\n, big world\r\n0\r\nTrailer: x\r\n\r\n"

  test("reads chunks and leaves what follows") {
    MemoryConnection.cutEverywhere(s"${chunked}next") { connection =>
      val input = new MessageInput(connection)
      val body  = new ChunkedBodyReader(input, HttpLimits())
      assertEquals(new String(readAll(body)), "hello, big world")
      assert(body.isFinished)
      assertEquals(new String(readAll(input)), "next")
    }
  }

  Seq[(String, () => Exception)](
    "interrupts" -> (() => new InterruptedException()),
    "timeouts"   -> (() => new SocketTimeoutException())
  ).foreach { case (name, interrupt) =>
    test(s"goes on after $name at every position") {
      val source   = new InterruptingReader(new MemoryConnection(chunked.map(_.toString)*), interrupt)
      val body     = new ChunkedBodyReader(new MessageInput(source), HttpLimits())
      val retrying = new ByteReader {
        def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
          InterruptingReader.retry(body.read(buffer, offset, length))
        }
      }
      assertEquals(new String(readAll(retrying)), "hello, big world")
    }
  }

  test("fails when the connection ends before the last chunk is complete") {
    (0 until chunked.length).foreach(length => intercept[EOFException](readBody(chunked.take(length))))
  }

  Seq(
    "empty size"                  -> "\r\nhello\r\n0\r\n\r\n",
    "sign"                        -> "+5\r\nhello\r\n0\r\n\r\n",
    "prefix"                      -> "0x5\r\nhello\r\n0\r\n\r\n",
    "space after the size"        -> "5 \r\nhello\r\n0\r\n\r\n",
    "size of too many digits"     -> "0000000000005\r\nhello\r\n0\r\n\r\n",
    "chunk longer than its size"  -> "4\r\nhello\r\n0\r\n\r\n",
    "chunk shorter than its size" -> "6\r\nhello\r\n0\r\n\r\n",
    "LF without CR"               -> "5\nhello\r\n0\r\n\r\n",
    "LF in an extension"          -> "5;a\nb\r\nhello\r\n0\r\n\r\n",
    "extension without a name"    -> "5;\r\nhello\r\n0\r\n\r\n",
    "malformed trailer"           -> "5\r\nhello\r\n0\r\nA : b\r\n\r\n"
  ).foreach { case (name, text) =>
    test(s"refuses for good: $name") {
      val body = new ChunkedBodyReader(new MessageInput(new MemoryConnection(text)), HttpLimits())
      intercept[HttpException](readAll(body))
      intercept[IOException](readAll(body))
      assert(!body.isFinished)
    }
  }

  test("refuses a body beyond the limit") {
    assertEquals(readBody(chunked, HttpLimits(maxBodyBytes = Some(16))), "hello, big world")
    val status = intercept[HttpException](readBody(chunked, HttpLimits(maxBodyBytes = Some(15)))).status
    assertEquals(status, StatusCode.PayloadTooLarge)
  }

  test("refuses extensions that are much longer than the body") {
    val chunk = s"1;${"x" * 1000}\r\na\r\n"
    assertEquals(readBody(chunk * 10 + "0\r\n\r\n"), "a" * 10)
    intercept[HttpException](readBody(chunk * 20 + "0\r\n\r\n"))
  }

  private def readBody(text: String, limits: HttpLimits = HttpLimits()): String = {
    new String(readAll(new ChunkedBodyReader(new MessageInput(new MemoryConnection(text)), limits)))
  }
}
