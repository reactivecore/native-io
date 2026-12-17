package net.reactivecore.nativeio.http.multipart

import java.nio.charset.StandardCharsets.UTF_8

import sttp.model.Header

import net.reactivecore.nativeio.TestConnections.{readAll, writeAll}
import net.reactivecore.nativeio.http.MemoryConnection

class MultipartWriterSpec extends munit.FunSuite {

  test("writes parts and the closing delimiter") {
    val output   = new MemoryConnection()
    val writer   = new MultipartWriter(output, "AAB")
    writeAll(writer.startPart(Seq(Multipart.formData("a", None))), "one".getBytes(UTF_8))
    writer.startPart(Nil)
    writer.finish()
    val expected = "--AAB\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\none\r\n--AAB\r\n\r\n\r\n--AAB--\r\n"
    assertEquals(output.written, expected)
    intercept[IllegalStateException](writer.finish())
  }

  test("writes a body without parts") {
    val output = new MemoryConnection()
    new MultipartWriter(output, "AAB").finish()
    assertEquals(output.written, "--AAB--\r\n")
  }

  test("writes what the reader reads back, with escaped UTF-8 file names") {
    val output   = new MemoryConnection()
    val writer   = new MultipartWriter(output, Multipart.newBoundary())
    val fileName = "x\"; name=\"other\\ ü"
    writeAll(writer.startPart(Seq(Multipart.formData("a", Some(fileName)))), "--content".getBytes(UTF_8))
    writer.finish()
    val boundary = output.written.drop(2).takeWhile(_ != '\r')
    val reader   = new MultipartReader(new MemoryConnection(output.written), boundary)
    val part     = reader.next().get
    assertEquals((part.name, part.fileName, new String(readAll(part), UTF_8)), (Some("a"), Some(fileName), "--content"))
    assertEquals(reader.next(), None)
  }

  test("refuses control characters in headers and writes nothing then") {
    intercept[IllegalArgumentException](Multipart.formData("a", Some("a\r\nX-Injected: yes")))
    val output = new MemoryConnection()
    val writer = new MultipartWriter(output, "AAB")
    intercept[IllegalArgumentException](writer.startPart(Seq(Header("X", "a\nb"))))
    assertEquals(output.written, "")
  }

  test("finds valid boundaries of multipart types only, and makes new ones") {
    assertEquals(Multipart.boundary("multipart/form-data; Boundary=\"a b\""), Some("a b"))
    assertEquals(Multipart.boundary("Multipart/Mixed ; boundary=AAB ; charset=utf-8"), Some("AAB"))
    assertEquals(Multipart.boundary("text/plain; boundary=AAB"), None)
    assertEquals(Multipart.boundary("multipart/mixed; boundary=" + "a" * 71), None)
    assertEquals(Multipart.boundary("multipart/mixed"), None)
    val boundary = Multipart.newBoundary()
    assert(Multipart.isBoundary(boundary))
    assertNotEquals(Multipart.newBoundary(), boundary)
  }
}
