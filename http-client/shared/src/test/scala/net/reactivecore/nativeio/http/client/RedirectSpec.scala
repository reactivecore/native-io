package net.reactivecore.nativeio.http.client

import scala.util.Using

import sttp.model.{Header, HeaderNames, Method, StatusCode, Uri}
import sttp.model.Uri.UriContext

import net.reactivecore.nativeio.TestConnections.{readAll, writeAll}
import net.reactivecore.nativeio.http.ResponseHead
import net.reactivecore.nativeio.http.server.{HttpHandler, TestServers}

class RedirectSpec extends munit.FunSuite {

  /**
   * Redirects `/<status>/<rest>` to `/<rest>`, `/elsewhere` to `/echo` on `localhost`, `/nohost` to a URI without host
   * and `/invalid` to one that cannot be resolved; echoes anything else.
   */
  private val handler: HttpHandler = (connection, request, response) => {
    val head = request.head
    val body = new String(readAll(request.body))
    head.target match {
      case "/nohost"                                 =>
        response.write(ResponseHead(StatusCode.Found, Seq(Header(HeaderNames.Location, "http:x"))), Array.empty)
      case "/invalid"                                =>
        response.write(ResponseHead(StatusCode.Found, Seq(Header(HeaderNames.Location, "//"))), Array.empty)
      case "/elsewhere"                              =>
        val location = s"http://localhost:${connection.local.getPort}/echo"
        response.write(ResponseHead(StatusCode.Found, Seq(Header(HeaderNames.Location, location))), Array.empty)
      case s"/$code/$rest" if code.forall(_.isDigit) =>
        response.write(ResponseHead(StatusCode(code.toInt), Seq(Header(HeaderNames.Location, s"/$rest"))), Array.empty)
      case target                                    =>
        val echo = Seq(head.method, target, head.header("Content-Type"), head.header("Authorization"), body)
        response.write(ResponseHead(StatusCode.Ok), echo.mkString(" ").getBytes)
    }
  }

  private val withBody = Seq(Header("Content-Type", "text/plain"), Header("Authorization", "Bearer t"))

  private val bytes = RequestBody.Bytes("x".getBytes)

  /** Runs `body` with a client and the URI of a server with [[handler]]. */
  private def withClient(maxRedirects: Int)(body: (HttpClient, Uri) => Unit): Unit = {
    TestServers.withServer(TestServers.options())(handler) { server =>
      Using.resource(new HttpClient(HttpClientOptions(maxRedirects = maxRedirects))) { client =>
        body(client, uri"http://127.0.0.1:${server.localAddress.getPort}")
      }
    }
  }

  /** Sends `request` and returns the status and the body of the response. */
  private def fetch(client: HttpClient, request: ClientRequest): (Int, String) = {
    client.send(request)(response => (response.head.status.code, new String(readAll(response.body))))
  }

  test("follows a GET after 303 and after 302 to a POST, and the same method and body otherwise") {
    withClient(maxRedirects = 2) { (client, server) =>
      def send(method: Method, path: String): String = {
        fetch(client, ClientRequest(method, server.withWholePath(path), withBody, bytes))._2
      }
      assertEquals(send(Method.POST, "303/echo"), "GET /echo None Some(Bearer t) ")
      assertEquals(send(Method.POST, "302/echo"), "GET /echo None Some(Bearer t) ")
      assertEquals(send(Method.PUT, "301/308/echo"), "PUT /echo Some(text/plain) Some(Bearer t) x")
      assertEquals(send(Method.POST, "307/echo"), "POST /echo Some(text/plain) Some(Bearer t) x")
    }
  }

  test("a redirect to another origin leaves out the credentials") {
    withClient(maxRedirects = 1) { (client, server) =>
      val request = ClientRequest(Method.GET, server.withWholePath("elsewhere"), withBody)
      assertEquals(fetch(client, request), (200, "GET /echo Some(text/plain) None "))
    }
  }

  test("a repeatable stream body is sent again") {
    withClient(maxRedirects = 1) { (client, server) =>
      val stream  = RequestBody.Stream(Some(1), writeAll(_, "x".getBytes), isRepeatable = true)
      val request = ClientRequest(Method.POST, server.withWholePath("307/echo"), body = stream)
      assertEquals(fetch(client, request), (200, "POST /echo None None x"))
    }
  }

  test("the limit, a stream body and an invalid target end following, the redirect is the response") {
    withClient(maxRedirects = 1) { (client, server) =>
      val stream = RequestBody.Stream(Some(1), writeAll(_, "x".getBytes))
      assertEquals(fetch(client, ClientRequest(Method.GET, server.withWholePath("301/302/echo")))._1, 302)
      assertEquals(fetch(client, ClientRequest(Method.POST, server.withWholePath("307/echo"), body = stream))._1, 307)
      assertEquals(fetch(client, ClientRequest(Method.GET, server.withWholePath("nohost")))._1, 302)
      assertEquals(fetch(client, ClientRequest(Method.GET, server.withWholePath("invalid")))._1, 302)
    }
    withClient(maxRedirects = 0) { (client, server) =>
      assertEquals(fetch(client, ClientRequest(Method.GET, server.withWholePath("301/echo")))._1, 301)
    }
  }
}
