package net.reactivecore.nativeio.tapir

import java.io.{ByteArrayInputStream, File}
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference

import sttp.model.{Header, Method, Part, StatusCode}
import sttp.tapir._
import sttp.tapir.generic.auto._

import net.reactivecore.nativeio.TestConnections.readAll
import net.reactivecore.nativeio.http.multipart.{Multipart, MultipartReader}
import net.reactivecore.nativeio.http.server.TestServers.awaitCondition
import net.reactivecore.nativeio.tapir.TapirTestServers._

class TapirMultipartSpec extends munit.FunSuite {
  private val formData = Seq(Header("Content-Type", "multipart/form-data; boundary=AAB"))

  private val filePart = "--AAB\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.txt\"\r\n\r\ncontent\r\n"

  test("reads declared parts as their types, skips others, and deletes part files once answered") {
    val received = new AtomicReference[File]()
    val upload   = endpoint.post.in("upload").in(multipartBody[Upload]).out(stringBody).handleSuccess { form =>
      received.set(form.file.body)
      s"${form.text} ${form.file.fileName.getOrElse("")} ${Files.readString(form.file.body.toPath)}"
    }
    val other    = "--AAB\r\nContent-Disposition: form-data; name=\"other\"\r\n\r\nignored\r\n"
    val text     = "--AAB\r\nContent-Disposition: form-data; name=\"text\"\r\n\r\nhello\r\n"
    withEndpoints(List(upload)) { server =>
      val reply = send(server, Method.POST, "/upload", formData, other + text + filePart + "--AAB--\r\n")
      assertEquals(reply.body, "hello a.txt content")
      awaitCondition(!received.get.exists())
    }
  }

  test("answers a malformed body with 400 and deletes the files of the parts read before") {
    val created = new AtomicReference[File]()
    val options = NativeIoSyncServerOptions.default.copy(createFile = _ => {
      created.set(Defaults.createTempFile())
      created.get
    })
    val upload  = endpoint.post.in("upload").in(multipartBody[Upload]).out(stringBody).handleSuccess(_ => "")
    withEndpoints(List(upload), options) { server =>
      val truncated = filePart + "--AAB\r\nContent-Disposition: form-data; name=\"text\"\r\n\r\nhel"
      assertEquals(send(server, Method.POST, "/upload", formData, truncated).status, StatusCode.BadRequest)
      assert(!created.get.exists())
    }
  }

  test("sends the declared parts with the boundary in the Content-Type") {
    val download = endpoint.get.in("form").out(multipartBody).handleSuccess { _ =>
      Seq(Part("a", "one".getBytes("UTF-8")), Part("b", "two".getBytes("UTF-8"), fileName = Some("b.txt")))
    }
    withEndpoints(List(download)) { server =>
      val reply    = send(server, Method.GET, "/form")
      val boundary = reply.header("Content-Type").flatMap(Multipart.boundary).get
      val body     = new ByteArrayInputStream(reply.body.getBytes("UTF-8"))
      val reader   = new MultipartReader((buffer, offset, length) => body.read(buffer, offset, length), boundary)
      val parts    = Iterator.continually(reader.next()).takeWhile(_.isDefined).flatten.map { part =>
        (part.name, part.fileName, new String(readAll(part), "UTF-8"))
      }
      assertEquals(parts.toList, List((Some("a"), None, "one"), (Some("b"), Some("b.txt"), "two")))
    }
  }
}

/** A form with a text field and a file. */
final case class Upload(text: String, file: Part[TapirFile])
