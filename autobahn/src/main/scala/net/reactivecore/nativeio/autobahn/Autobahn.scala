package net.reactivecore.nativeio.autobahn

import scala.util.control.NonFatal

import sttp.tapir._
import sttp.ws.{WebSocketClosed, WebSocketFrame}

import net.reactivecore.nativeio.TcpConnection
import net.reactivecore.nativeio.http.websocket.{WebSocket, WebSocketOptions}
import net.reactivecore.nativeio.tapir.{NativeIoSyncServer, NativeIoSyncServerOptions, OxStreams}

/**
 * The peers of the Autobahn test suite: an echo server for its fuzzing client, and an echo client for its fuzzing
 * server.
 */
object Autobahn {

  /** Largest frame and message, above the 16 MiB of the suite's largest cases. */
  val MaxMessage: Int = 32 * 1024 * 1024

  /** The name the client reports its results under. */
  val Agent: String = "rc-native-io"

  /** The limits of both peers. */
  val Options: WebSocketOptions = WebSocketOptions(maxFrameBytes = MaxMessage, maxMessageBytes = MaxMessage)

  /**
   * Runs a peer.
   *
   * @param args
   *   `server PORT`, which serves until the process ends, or `client HOST PORT`, which runs all cases of a fuzzing
   *   server
   */
  def main(args: Array[String]): Unit = {
    args.toList match {
      case List("server", port)       => serve(port.toInt)
      case List("client", host, port) => runCases(host, port.toInt)
      case _                          =>
        System.err.println("usage: Autobahn server PORT | client HOST PORT")
        sys.exit(2)
    }
  }

  /** Echoes the messages of every WebSocket on `/` with a tapir endpoint. */
  private def serve(port: Int): Unit = {
    val echo = endpoint.get
      .out(webSocketBodyRaw(OxStreams).concatenateFragmentedFrames(true).autoPongOnPing(true))
      .handleSuccess(_ => (frames => frames.filter(_.isInstanceOf[WebSocketFrame.Data[?]])))
    NativeIoSyncServer()
      .port(port)
      .options(NativeIoSyncServerOptions.default.copy(webSocket = Options))
      .addEndpoint(echo)
      .startAndWait()
  }

  /** Runs each case of the fuzzing server at `host:port`, then lets it write its reports. */
  private def runCases(host: String, port: Int): Unit = {
    val counter = open(host, port, "/getCaseCount")
    val count   = counter.receive() match {
      case WebSocketFrame.Text(payload, _, _) => payload.toInt
      case other                              => throw new IllegalStateException(s"No case count: $other")
    }
    untilClosed(counter)(_ => ())
    (1 to count).foreach { number =>
      try {
        val socket = open(host, port, s"/runCase?case=$number&agent=$Agent")
        untilClosed(socket) {
          case data: WebSocketFrame.Data[?] => socket.send(data)
          case _                            => ()
        }
      } catch {
        case NonFatal(e) => System.err.println(s"Case $number: $e")
      }
    }
    untilClosed(open(host, port, s"/updateReports?agent=$Agent"))(_ => ())
  }

  /** Passes the frames of `socket` to `react` until it is closed. */
  private def untilClosed(socket: WebSocket)(react: WebSocketFrame => Unit): Unit = {
    try {
      Iterator.continually(socket.receive()).foreach(react)
    } catch {
      case _: WebSocketClosed => ()
    }
  }

  private def open(host: String, port: Int, target: String): WebSocket = {
    WebSocket.connect(TcpConnection.connect(host, port), s"$host:$port", target, options = Options)
  }
}
