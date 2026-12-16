package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.util.concurrent.CountDownLatch
import scala.concurrent.duration._
import scala.util.{Try, Using}

import sttp.model.StatusCode

import net.reactivecore.nativeio.TestConnections.{ShortMillis, readAll, writeAll}
import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.server.TestServers._

class TimeoutSpec extends munit.FunSuite {
  private val short = ShortMillis.millis

  test("closes a connection that stays idle") {
    val events = new RecordedEvents()
    withServer(options(events).copy(idleTimeout = short))(echo) { server =>
      Using.resource(connect(server)) { client =>
        assertEquals(readAll(client).length, 0)
      }
    }
    assertEquals(events.lines, Seq("timed out Idle"))
  }

  test("answers a slow request head with 408 and closes the connection") {
    val events = new RecordedEvents()
    withServer(options(events).copy(headTimeout = short))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\n".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 408 "))
      }
    }
    assertEquals(events.lines, Seq("timed out Head"))
  }

  test("answers a slow request body with 408 and closes the connection") {
    val events = new RecordedEvents()
    withServer(options(events).copy(bodyTimeout = Some(short)))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nab".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 408 "))
      }
    }
    assertEquals(events.lines, Seq("timed out Body POST /", "handled POST / 408"))
  }

  test("measures the response timeout from the end of the request head") {
    withServer(options().copy(responseTimeout = Some(short)))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\n".getBytes)
        Thread.sleep(2 * ShortMillis)
        writeAll(client, "Host: x\r\nConnection: close\r\n\r\n".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 200 "), "no response")
      }
    }
  }

  test("reports a stall within an unread body as a body timeout") {
    val events               = new RecordedEvents()
    val handler: HttpHandler = (_, _, response) => response.write(ResponseHead(StatusCode.Ok))
    withServer(options(events).copy(idleTimeout = short))(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nab".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 200 "))
      }
    }
    assertEquals(events.lines, Seq("handled POST / 200", "timed out Body"))
  }

  test("ends a response the client does not read") {
    val events               = new RecordedEvents()
    val ended                = new CountDownLatch(1)
    val handler: HttpHandler = (_, _, response) => {
      try {
        val writer = response.start(ResponseHead(StatusCode.Ok))
        while (true) {
          writeAll(writer, new Array[Byte](64 * 1024))
        }
      } finally {
        ended.countDown()
      }
    }
    withServer(options(events).copy(responseTimeout = Some(short)))(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes)
        awaitOpen(ended)
        assert(Try(readAll(client)).fold(_.isInstanceOf[IOException], _ => true))
      }
    }
    assertEquals(events.lines, Seq("timed out Response GET /"))
    assert(events.failures.isEmpty, events.failures)
  }
}
