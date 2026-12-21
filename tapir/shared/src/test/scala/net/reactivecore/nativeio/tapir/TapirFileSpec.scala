package net.reactivecore.nativeio.tapir

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicReference

import scala.util.Using

import sttp.model.{Header, Method, StatusCode}
import sttp.tapir._
import sttp.tapir.server.model.EndpointExtensions._

import net.reactivecore.nativeio.Eventually.Options
import net.reactivecore.nativeio.TestConnections.writeAll
import net.reactivecore.nativeio.http.{HttpClientConnection, RequestHead}
import net.reactivecore.nativeio.http.server.TestServers.connect
import net.reactivecore.nativeio.tapir.TapirTestServers._

class TapirFileSpec extends munit.FunSuite {

  test("writes a file body to a file that is deleted once the request is answered") {
    val received = new AtomicReference[File]()
    val upload   = endpoint.post.in("upload").in(fileBody).out(stringBody).handleSuccess { file =>
      received.set(file)
      Files.readString(file.toPath)
    }
    withEndpoints(List(upload)) { server =>
      assertEquals(send(server, Method.POST, target = "/upload", body = "content").body, "content")
      eventually(assert(!received.get.exists()))
    }
  }

  test("writes a file body into the file that createFile made, keeping its permissions") {
    val permissions = new AtomicReference[String]()
    val options     = NativeIoSyncServerOptions.default.copy(
      createFile = _ => {
        val file = Defaults.createTempFile()
        Files.setPosixFilePermissions(file.toPath, PosixFilePermissions.fromString("rw-------"))
        file
      },
      deleteFile = file => {
        permissions.set(PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath)))
        file.delete(): Unit
      }
    )
    val upload      = endpoint.post.in("upload").in(fileBody).out(stringBody).handleSuccess(_ => "")
    withEndpoints(List(upload), options) { server =>
      assertEquals(send(server, Method.POST, target = "/upload", body = "content").status, StatusCode.Ok)
      eventually(assertEquals(permissions.get, "rw-------"))
    }
  }

  test("deletes the file of a body above the limit of its endpoint") {
    val created = new AtomicReference[File]()
    val options = NativeIoSyncServerOptions.default.copy(createFile = _ => {
      created.set(Defaults.createTempFile())
      created.get
    })
    val upload  = endpoint.post.in("upload").maxRequestBodyLength(4).in(fileBody).out(stringBody).handleSuccess(_ => "")
    withEndpoints(List(upload), options) { server =>
      Using.resource(new HttpClientConnection(connect(server))) { http =>
        val body = http.startRequest(RequestHead(Method.POST, "/upload", Seq(Header("Host", "localhost"))))
        writeAll(body, "12345".getBytes("UTF-8"))
        body.finish()
        assertEquals(http.readResponse().head.status, StatusCode.PayloadTooLarge)
      }
      assert(!created.get.exists())
    }
  }

  test("sends a file, whole or a range of it") {
    val file     = Files.createTempFile("tapir-file-spec", ".txt").toFile
    Files.writeString(file.toPath, "0123456789")
    val download = endpoint.get
      .in("file")
      .in(query[Option[Long]]("start"))
      .in(query[Option[Long]]("end"))
      .out(fileRangeBody)
      .handleSuccess { case (start, end) =>
        FileRange(file, Option.when(start.isDefined || end.isDefined)(RangeValue(start, end, file.length())))
      }
    try {
      withEndpoints(List(download)) { server =>
        def get(target: String): (String, Option[String]) = {
          val reply = send(server, Method.GET, target)
          (reply.body, reply.header("Content-Length"))
        }
        assertEquals(get("/file"), ("0123456789", None))
        assertEquals(get("/file?start=2&end=4"), ("234", Some("3")))
        assertEquals(get("/file?start=7"), ("789", Some("3")))
        assertEquals(get("/file?end=2"), ("89", Some("2")))
      }
    } finally {
      file.delete(): Unit
    }
  }
}
