package net.reactivecore.nativeio.http.multipart

import java.nio.charset.StandardCharsets.ISO_8859_1

import net.reactivecore.nativeio.ByteReader
import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.MemoryConnection
import net.reactivecore.nativeio.http.MemoryConnection.cutEverywhere

class MultipartReaderSpec extends munit.FunSuite {
  private val two = "preamble\r\n--AAB\r\n" +
    "Content-Disposition: form-data; name=\"a\"\r\n\r\n" +
    "one\r\n--AAB \t\r\n" +
    "Content-Disposition: form-data; name=\"b\"; filename=\"b.txt\"\r\nContent-Type: text/plain\r\n\r\n" +
    "two\r\n--AAB--\r\nepilogue"

  test("reads the parts of a body, cut anywhere, without preamble and epilogue") {
    cutEverywhere(two) { connection =>
      assertEquals(parts(connection), List((Some("a"), None, "one"), (Some("b"), Some("b.txt"), "two")))
    }
  }

  test("ends a part only at a line starting with the whole boundary") {
    val body = "--AAB\r\n\r\nx--AAB\r\n--AA\r\n--AAB--"
    cutEverywhere(body) { connection =>
      assertEquals(parts(connection).map(_._3), List("x--AAB\r\n--AA"))
    }
  }

  test("refuses a line in a part that starts with the delimiter") {
    cutEverywhere("--AAB\r\n\r\nx\r\n--AABC\r\n--AAB--") { connection =>
      intercept[MultipartException](parts(connection))
    }
  }

  test("skips what is left of a part, and refuses to read it afterwards") {
    val reader = new MultipartReader(new MemoryConnection(two), "AAB")
    val first  = reader.next().get
    assertEquals(reader.next().flatMap(_.name), Some("b"))
    intercept[IllegalStateException](first.read(new Array[Byte](1), 0, 1))
    assertEquals(reader.next(), None)
    assertEquals(reader.next(), None)
  }

  test("reads a body without parts") {
    assertEquals(parts(new MemoryConnection("--AAB--\r\n")), Nil)
  }

  test("refuses bodies that end early or have malformed delimiter lines or heads") {
    val malformed = Seq(
      "",
      "--AAB\r\n\r\nbody",
      "--AAB\r\n\r\nbody\r\n--AAB",
      "--AABx\r\n\r\nbody\r\n--AAB--",
      "--AAB\r\nno header\r\n\r\nbody\r\n--AAB--",
      "--AAB\r\nContent-Disposition: form-data; name=\"a\r\n\r\nbody\r\n--AAB--"
    )
    malformed.foreach { body =>
      intercept[MultipartException](parts(new MemoryConnection(body)))
    }
  }

  test("refuses heads and part counts above the limits") {
    val limits = MultipartLimits(maxHeadBytes = 20, maxParts = 1)
    val head   = "--AAB\r\nX-Long: " + "x" * 20 + "\r\n\r\nbody\r\n--AAB--"
    intercept[MultipartException](parts(new MemoryConnection(head), limits))
    intercept[MultipartException](parts(new MemoryConnection(two), limits))
  }

  test("decodes names as UTF-8 and unescapes quoted strings") {
    val name = "\"a\\\"b \\\\ ü\""
    val body = s"--AAB\r\nContent-Disposition: form-data; NAME=x; filename=$name\r\n\r\n\r\n--AAB--"
    val raw  = new String(body.getBytes("UTF-8"), ISO_8859_1)
    assertEquals(parts(new MemoryConnection(raw)), List((Some("x"), Some("a\"b \\ ü"), "")))
  }

  test("keeps a backslash that escapes neither a quote nor a backslash") {
    val body = "--AAB\r\nContent-Disposition: form-data; name=a; filename=\"C:\\dir\\a.txt\"\r\n\r\n\r\n--AAB--"
    assertEquals(parts(new MemoryConnection(body)).map(_._2), List(Some("C:\\dir\\a.txt")))
  }

  test("refuses limits out of their range") {
    intercept[IllegalArgumentException](MultipartLimits(maxHeadBytes = Int.MaxValue))
    intercept[IllegalArgumentException](MultipartLimits(maxHeadBytes = 0))
    intercept[IllegalArgumentException](MultipartLimits(maxParts = 0))
  }

  /** Returns name, file name and body of each part. */
  private def parts(
      body: ByteReader,
      limits: MultipartLimits = MultipartLimits()
  ): List[(Option[String], Option[String], String)] = {
    val reader = new MultipartReader(body, "AAB", limits)
    Iterator
      .continually(reader.next())
      .takeWhile(_.isDefined)
      .flatten
      .map(part => (part.name, part.fileName, new String(readAll(part), ISO_8859_1)))
      .toList
  }
}
