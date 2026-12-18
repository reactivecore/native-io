package net.reactivecore.nativeio.http.server

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.util.Using

import ox.never
import sttp.model.StatusCode

import net.reactivecore.nativeio.TcpConnection
import net.reactivecore.nativeio.TestConnections.{readAll, readExactly, writeAll}
import net.reactivecore.nativeio.http.{Request, ResponseHead}
import net.reactivecore.nativeio.http.server.TestServers._

class DisconnectSpec extends munit.FunSuite {
  private val get  = "GET /block HTTP/1.1\r\nHost: x\r\n\r\n"
  private val post = "POST /block HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nhello"

  Seq[(String, String, TcpConnection => Unit)](
    ("closes the connection", get, _.close()),
    ("ends its outgoing direction", get, _.shutdownOutput()),
    ("closes after sending the body", post, _.close())
  ).foreach { case (name, request, disconnect) =>
    test(s"interrupts the handler when the client $name, without reporting it") {
      val events  = new RecordedEvents()
      val blocked = new BlockingHandler()
      withServer(options(events))(blocked) { server =>
        Using.resource(connect(server)) { client =>
          writeAll(client, request.getBytes)
          awaitOpen(blocked.started)
          disconnect(client)
          awaitOpen(blocked.finalized)
        }
        assertEquals(exchange(server, "/"), (StatusCode.Ok, ""))
      }
      assertEquals(events.lines, Seq("handled POST / 200"))
    }
  }

  test("answers pipelined requests in order without interrupting the handler") {
    val release              = new CountDownLatch(1)
    val handler: HttpHandler = (_, request, response) => {
      if (request.head.target == "/first") {
        release.await()
      }
      response.write(ResponseHead(StatusCode.Ok), request.head.target.getBytes)
    }
    withServer(options())(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET /first HTTP/1.1\r\nHost: x\r\n\r\nGET /second HTTP/1.1\r\nHost: x\r\n\r\n".getBytes)
        Thread.sleep(PipelineSettleMillis)
        release.countDown()
        val first  = "HTTP/1.1 200 \r\nContent-Length: 6\r\n\r\n/first"
        val second = "HTTP/1.1 200 \r\nContent-Length: 7\r\n\r\n/second"
        assertEquals(new String(readExactly(client, first.length + second.length)), first + second)
      }
    }
  }

  test("does not interrupt a handler that goes on after its response when the client then disconnects") {
    val events               = new RecordedEvents()
    val release              = new CountDownLatch(1)
    val completed            = new AtomicBoolean(false)
    val handler: HttpHandler = (_, _, response) => {
      response.write(ResponseHead(StatusCode.Ok))
      release.await()
      completed.set(true)
    }
    withServer(options(events))(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes)
        val response = "HTTP/1.1 200 \r\nContent-Length: 0\r\n\r\n"
        assertEquals(new String(readExactly(client, response.length)), response)
      }
      Thread.sleep(PipelineSettleMillis)
      release.countDown()
    }
    assert(completed.get)
    assertEquals(events.lines, Seq("handled GET / 200"))
  }

  test("does not interrupt a handler when the client disconnects before the disconnect watch delay") {
    val started              = new CountDownLatch(1)
    val release              = new CountDownLatch(1)
    val completed            = new AtomicBoolean(false)
    val handler: HttpHandler = (_, _, _) => {
      started.countDown()
      release.await()
      completed.set(true)
    }
    withServer(options().copy(disconnectWatchDelay = 1.hour))(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, get.getBytes)
        awaitOpen(started)
      }
      Thread.sleep(PipelineSettleMillis)
      release.countDown()
    }
    assert(completed.get)
  }

  /** Milliseconds for the second of two pipelined requests, or the end of a connection, to arrive. */
  private val PipelineSettleMillis = 100L
}

/** Reads the body of requests to `/block`, then blocks until interrupted; answers others with 200. */
private final class BlockingHandler extends HttpHandler {
  val started   = new CountDownLatch(1)
  val finalized = new CountDownLatch(1)

  def handle(connection: ConnectionInfo, request: Request, response: ResponseSender): Unit = {
    if (request.head.target == "/block") {
      try {
        readAll(request.body)
        started.countDown()
        never
      } finally {
        finalized.countDown()
      }
    } else {
      response.write(ResponseHead(StatusCode.Ok))
    }
  }
}
