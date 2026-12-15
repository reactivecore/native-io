package net.reactivecore.nativeio.http.server

import java.io.IOException
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch}
import scala.concurrent.duration._
import scala.util.{Try, Using}

import sttp.model.StatusCode

import net.reactivecore.nativeio.TestConnections.{ShortMillis, readAll, writeAll}
import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.server.TestServers._

class TimeoutSpec extends munit.FunSuite {
  private val short = ShortMillis.millis

  test("closes a connection that stays idle") {
    withServer(options().copy(idleTimeout = short))(echo) { server =>
      Using.resource(connect(server)) { client =>
        assertEquals(readAll(client).length, 0)
      }
    }
  }

  test("answers a slow request head with 408 and closes the connection") {
    withServer(options().copy(headTimeout = short))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\n".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 408 "))
      }
    }
  }

  test("answers a slow request body with 408 and closes the connection") {
    withServer(options().copy(bodyTimeout = Some(short)))(echo) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nab".getBytes)
        assert(new String(readAll(client)).startsWith("HTTP/1.1 408 "))
      }
    }
  }

  test("ends a response the client does not read") {
    val errors               = new ConcurrentLinkedQueue[Throwable]()
    val ended                = new CountDownLatch(1)
    val handler: HttpHandler = (_, response) => {
      try {
        val writer = response.start(ResponseHead(StatusCode.Ok))
        while (true) {
          writeAll(writer, new Array[Byte](64 * 1024))
        }
      } finally {
        ended.countDown()
      }
    }
    withServer(options(errors).copy(responseTimeout = Some(short)))(handler) { server =>
      Using.resource(connect(server)) { client =>
        writeAll(client, "GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes)
        awaitOpen(ended)
        assert(Try(readAll(client)).fold(_.isInstanceOf[IOException], _ => true))
      }
    }
    assert(errors.isEmpty, errors)
  }
}
