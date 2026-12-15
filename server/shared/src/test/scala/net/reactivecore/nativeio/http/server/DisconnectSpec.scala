package net.reactivecore.nativeio.http.server

import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch}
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
      val errors  = new ConcurrentLinkedQueue[Throwable]()
      val blocked = new BlockingHandler()
      withServer(options(errors))(blocked) { server =>
        Using.resource(connect(server)) { client =>
          writeAll(client, request.getBytes)
          awaitOpen(blocked.started)
          disconnect(client)
          awaitOpen(blocked.finalized)
        }
        assertEquals(exchange(server, "/"), (StatusCode.Ok, ""))
      }
      assert(errors.isEmpty, errors)
    }
  }

  test("answers pipelined requests in order without interrupting the handler") {
    val release              = new CountDownLatch(1)
    val handler: HttpHandler = (request, response) => {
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

  /** Milliseconds for the second of two pipelined requests to arrive. */
  private val PipelineSettleMillis = 100L
}

/** Reads the body of requests to `/block`, then blocks until interrupted; answers others with 200. */
private final class BlockingHandler extends HttpHandler {
  val started   = new CountDownLatch(1)
  val finalized = new CountDownLatch(1)

  def handle(request: Request, response: ResponseSender): Unit = {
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
