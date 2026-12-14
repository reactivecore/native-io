package net.reactivecore.nativeio.http

import java.io.{EOFException, IOException}
import java.nio.charset.StandardCharsets.ISO_8859_1

import sttp.model.{Header, Method, StatusCode}

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.TestConnections.{readAll, writeAll}
import net.reactivecore.nativeio.http.message.{BodyLength, BodyReader, MessageBodyWriter, MessageInput, MessageOutput}

class BodySpec extends munit.FunSuite {
  private val chunked = "5\r\nhello\r\n00B;a=b;c\r\n, big world\r\n0\r\nTrailer: x\r\n\r\n"

  test("reads a body of fixed length and leaves what follows") {
    MemoryConnection.cutEverywhere("hello, next") { connection =>
      val input = new MessageInput(connection)
      assertEquals(readBody(input, BodyLength.Fixed(5)), "hello")
      assertEquals(readBody(input, BodyLength.UntilEnd), ", next")
    }
  }

  test("reads a chunked body and leaves what follows") {
    MemoryConnection.cutEverywhere(s"${chunked}next") { connection =>
      val input = new MessageInput(connection)
      assertEquals(readBody(input, BodyLength.Chunked), "hello, big world")
      assertEquals(readBody(input, BodyLength.UntilEnd), "next")
    }
  }

  test("goes on reading a chunked body after interrupts at every position") {
    val connection  = new MemoryConnection(chunked.map(_.toString)*)
    var interrupted = false
    val source      = new ByteReader {
      def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
        interrupted = !interrupted
        if (interrupted) {
          throw new InterruptedException()
        }
        connection.read(buffer, offset, length)
      }
    }
    val body        = BodyReader(new MessageInput(source), BodyLength.Chunked, HttpLimits())
    val retrying    = new ByteReader {
      def read(buffer: Array[Byte], offset: Int, length: Int): Int = {
        try {
          body.read(buffer, offset, length)
        } catch {
          case _: InterruptedException => read(buffer, offset, length)
        }
      }
    }
    assertEquals(new String(readAll(retrying)), "hello, big world")
  }

  test("refuses chunk extensions that are much longer than the body") {
    val extension = "x" * 1000
    assertEquals(readBody(s"1;$extension\r\na\r\n" * 10 + "0\r\n\r\n", BodyLength.Chunked), "a" * 10)
    intercept[HttpException](readBody(s"1;$extension\r\na\r\n" * 20 + "0\r\n\r\n", BodyLength.Chunked))
  }

  test("fails when the connection ends within a body") {
    intercept[EOFException](readBody("hell", BodyLength.Fixed(5)))
    (0 until chunked.length).foreach { length =>
      intercept[EOFException](readBody(chunked.take(length), BodyLength.Chunked))
    }
  }

  Seq(
    "empty size"              -> "\r\nhello\r\n0\r\n\r\n",
    "sign"                    -> "+5\r\nhello\r\n0\r\n\r\n",
    "prefix"                  -> "0x5\r\nhello\r\n0\r\n\r\n",
    "space after the size"    -> "5 \r\nhello\r\n0\r\n\r\n",
    "size beyond the limit"   -> "0000000000005\r\nhello\r\n0\r\n\r\n",
    "chunk longer than size"  -> "4\r\nhello\r\n0\r\n\r\n",
    "chunk shorter than size" -> "6\r\nhello\r\n0\r\n\r\n",
    "LF without CR"           -> "5\nhello\r\n0\r\n\r\n",
    "LF in an extension"      -> "5;a\nb\r\nhello\r\n0\r\n\r\n",
    "malformed trailer"       -> "5\r\nhello\r\n0\r\nA : b\r\n\r\n"
  ).foreach { case (name, text) =>
    test(s"refuses a chunked body: $name") {
      val reader = bodyReader(text, BodyLength.Chunked)
      intercept[HttpException](readAll(reader))
      intercept[IOException](readAll(reader))
      assert(!reader.isFinished)
    }
  }

  test("refuses bodies beyond the limit") {
    val limits = HttpLimits(maxBody = Some(15))
    val status = intercept[HttpException](readBody(chunked, BodyLength.Chunked, limits)).status
    assertEquals(status, StatusCode.PayloadTooLarge)
    intercept[HttpException](readBody("x" * 16, BodyLength.UntilEnd, limits))
    intercept[HttpException](requestLength(limits, "Content-Length" -> "16"))
    assertEquals(readBody(chunked, BodyLength.Chunked, HttpLimits(maxBody = Some(16))), "hello, big world")
  }

  test("finds the length of a request body") {
    assertEquals(requestLength(), BodyLength.Fixed(0))
    assertEquals(requestLength("content-length" -> "010"), BodyLength.Fixed(10))
    assertEquals(requestLength("Transfer-Encoding" -> "Chunked"), BodyLength.Chunked)
  }

  test("refuses ambiguous lengths") {
    Seq(
      Seq("Content-Length"    -> "5", "Content-Length"          -> "5"),
      Seq("Content-Length"    -> "5, 5"),
      Seq("Content-Length"    -> "+5"),
      Seq("Content-Length"    -> ""),
      Seq("Content-Length"    -> "1234567890123456789"),
      Seq("Content-Length"    -> "5", "Transfer-Encoding"       -> "chunked"),
      Seq("Transfer-Encoding" -> ""),
      Seq("Transfer-Encoding" -> "gzip"),
      Seq("Transfer-Encoding" -> "chunked, gzip"),
      Seq("Transfer-Encoding" -> "chunked", "Transfer-Encoding" -> "chunked"),
      Seq("Transfer-Encoding" -> "chunked,")
    ).foreach { headers =>
      assertEquals(intercept[HttpException](requestLength(headers*)).status, StatusCode.BadRequest, headers)
    }
    val gzip = intercept[HttpException](requestLength("Transfer-Encoding" -> "gzip, chunked"))
    assertEquals(gzip.status, StatusCode.NotImplemented)
    val old  = RequestHead(Method.POST, "/", Seq(Header("Transfer-Encoding", "chunked")), HttpVersion.Http10)
    intercept[HttpException](BodyLength.ofRequest(old, HttpLimits()))
  }

  test("finds the length of a response body") {
    val five = Seq(Header("Content-Length", "5"))
    assertEquals(responseLength(Method.GET, StatusCode.Ok, five), BodyLength.Fixed(5))
    assertEquals(responseLength(Method.GET, StatusCode.Ok, Nil), BodyLength.UntilEnd)
    assertEquals(responseLength(Method.HEAD, StatusCode.Ok, five), BodyLength.Fixed(0))
    assertEquals(responseLength(Method.GET, StatusCode.NoContent, Nil), BodyLength.Fixed(0))
    assertEquals(responseLength(Method.GET, StatusCode.NotModified, five), BodyLength.Fixed(0))
    assertEquals(responseLength(Method.GET, StatusCode.SwitchingProtocols, Nil), BodyLength.UntilEnd)
    assertEquals(responseLength(Method.CONNECT, StatusCode.Ok, Nil), BodyLength.UntilEnd)
  }

  test("writes bodies") {
    assertEquals(written(Some(BodyLength.Fixed(10)), "hello", "", "world"), "helloworld")
    assertEquals(written(Some(BodyLength.UntilEnd), "hello", "world"), "helloworld")
    assertEquals(written(None, "hello"), "")
    val large = "x" * 10000
    assertEquals(
      written(Some(BodyLength.Chunked), "hello", "", large),
      s"5\r\nhello\r\n2710\r\n$large\r\n0\r\nA: b\r\n\r\n"
    )
  }

  test("refuses to write a body that differs from its length") {
    intercept[IllegalStateException](written(Some(BodyLength.Fixed(6)), "hello"))
    intercept[IllegalArgumentException](written(Some(BodyLength.Fixed(4)), "hello"))
  }

  private def bodyReader(text: String, length: BodyLength): BodyReader = {
    BodyReader(new MessageInput(new MemoryConnection(text)), length, HttpLimits())
  }

  private def readBody(text: String, length: BodyLength, limits: HttpLimits = HttpLimits()): String = {
    readBody(new MessageInput(new MemoryConnection(text)), length, limits)
  }

  private def readBody(input: MessageInput, length: BodyLength): String = readBody(input, length, HttpLimits())

  private def readBody(input: MessageInput, length: BodyLength, limits: HttpLimits): String = {
    val reader = BodyReader(input, length, limits)
    val text   = new String(readAll(reader), ISO_8859_1)
    assert(reader.isFinished)
    text
  }

  private def requestLength(headers: (String, String)*): BodyLength = requestLength(HttpLimits(), headers*)

  private def requestLength(limits: HttpLimits, headers: (String, String)*): BodyLength = {
    BodyLength.ofRequest(RequestHead(Method.POST, "/", headers.map { case (n, v) => Header(n, v) }), limits)
  }

  private def responseLength(method: Method, status: StatusCode, headers: Seq[Header]): BodyLength = {
    BodyLength.ofResponse(method, ResponseHead(status, headers), HttpLimits())
  }

  /** Returns what is sent for a body of `parts` with a trailer. */
  private def written(length: Option[BodyLength], parts: String*): String = {
    val connection = new MemoryConnection()
    val writer     = new MessageBodyWriter(new MessageOutput(connection), length, () => ())
    parts.foreach(part => writeAll(writer, part.getBytes(ISO_8859_1)))
    writer.finish(Seq(Header("A", "b")))
    connection.written
  }
}
