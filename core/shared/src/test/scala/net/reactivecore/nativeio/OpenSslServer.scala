package net.reactivecore.nativeio

import java.io.IOException
import java.nio.file.{Files, Path}
import scala.annotation.tailrec

import net.reactivecore.nativeio.TestConnections._

/**
 * A TLS server for one client at a time, run by the `openssl s_server` command.
 *
 * It sends what `send` gets and collects what it receives. Without `-quiet` among the `arguments`, it reports on the
 * connection as well, and takes commands.
 */
final class OpenSslServer(directory: Path, arguments: String*) extends AutoCloseable {
  private val port       = withListener()(_.localAddress.getPort)
  private val outputFile = Files.createTempFile(directory, "server", ".out")
  private val process    = OpenSslServer.start(
    Seq("s_server", "-accept", port.toString) ++ arguments,
    outputFile,
    Files.createTempFile(directory, "server", ".err")
  )

  /** Connects to the server without TLS, waiting until it listens. */
  def connect(): TcpConnection = {
    val deadline = System.currentTimeMillis() + Fork.TimeoutMillis

    @tailrec
    def attempt(): TcpConnection = {
      val result =
        try {
          Some(TcpConnection.connect("127.0.0.1", port))
        } catch {
          case e: IOException if System.currentTimeMillis() > deadline => throw e
          case _: IOException                                          => None
        }
      result match {
        case Some(connection) => connection
        case None             =>
          Thread.sleep(10)
          attempt()
      }
    }
    attempt()
  }

  def send(bytes: Array[Byte]): Unit = {
    process.getOutputStream.write(bytes)
    process.getOutputStream.flush()
  }

  /** Returns everything the server received and reported. */
  def output: Array[Byte] = Files.readAllBytes(outputFile)

  /** Waits until `condition` holds for the output. */
  def awaitOutput(condition: Array[Byte] => Boolean): Unit = {
    val deadline = System.currentTimeMillis() + Fork.TimeoutMillis
    while (!condition(output)) {
      if (System.currentTimeMillis() > deadline) {
        throw new AssertionError(s"Unexpected server output: ${new String(output.take(4096))}")
      }
      Thread.sleep(10)
    }
  }

  def awaitText(text: String): Unit = awaitOutput(new String(_).contains(text))

  /** Ends the server at once, which cuts off its client. */
  def close(): Unit = {
    process.destroyForcibly()
    process.waitFor()
  }
}

object OpenSslServer {

  /** Whether the command is OpenSSL, not LibreSSL. */
  lazy val isOpenSsl: Boolean = {
    val output = Files.createTempFile("openssl", ".out")
    start(Seq("version"), output, output).waitFor()
    new String(Files.readAllBytes(output)).startsWith("OpenSSL")
  }

  /** Creates a key and a self-signed certificate for `names`, such as `DNS:localhost`. */
  def createCertificate(directory: Path, names: String*): TestCertificate = {
    val key         = Files.createTempFile(directory, "key", ".pem")
    val certificate = Files.createTempFile(directory, "certificate", ".pem")
    val command     = Seq("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "30", "-subj", "/CN=rc-native-io test")
    val files       = Seq("-keyout", key.toString, "-out", certificate.toString)
    val extensions  =
      Seq("-addext", s"subjectAltName=${names.mkString(",")}", "-addext", "extendedKeyUsage=serverAuth")
    run(directory, command ++ files ++ extensions)
    TestCertificate(key, certificate)
  }

  /** Creates a key and a certificate for `name`, signed by `issuer`. */
  def createSignedCertificate(directory: Path, name: String, issuer: TestCertificate): TestCertificate = {
    val key         = Files.createTempFile(directory, "key", ".pem")
    val certificate = Files.createTempFile(directory, "certificate", ".pem")
    val request     = Files.createTempFile(directory, "request", ".pem")
    val extensions  = Files.createTempFile(directory, "extensions", ".cnf")
    Files.write(extensions, s"subjectAltName=$name\nextendedKeyUsage=serverAuth\n".getBytes)
    val subject     = Seq("-newkey", "rsa:2048", "-nodes", "-subj", "/CN=rc-native-io signed test")
    run(directory, Seq("req", "-new", "-keyout", key.toString, "-out", request.toString) ++ subject)
    val authority   = Seq("-CA", issuer.certificate.toString, "-CAkey", issuer.key.toString, "-set_serial", "2")
    val files       = Seq("-in", request.toString, "-out", certificate.toString, "-extfile", extensions.toString)
    run(directory, Seq("x509", "-req", "-sha256", "-days", "30") ++ authority ++ files)
    TestCertificate(key, certificate)
  }

  /** Runs an `openssl` command; fails when it does. */
  private def run(directory: Path, arguments: Seq[String]): Unit = {
    val log = Files.createTempFile(directory, "openssl", ".log")
    if (start(arguments, log, log).waitFor() != 0) {
      throw new AssertionError(s"openssl failed: ${new String(Files.readAllBytes(log))}")
    }
  }

  private def start(arguments: Seq[String], output: Path, errors: Path): Process = {
    val builder = new ProcessBuilder(("openssl" +: arguments)*)
    builder.redirectOutput(output.toFile)
    if (output == errors) {
      builder.redirectErrorStream(true)
    } else {
      builder.redirectError(errors.toFile)
    }
    builder.start()
  }
}

/** Files of a certificate and its key. */
case class TestCertificate(key: Path, certificate: Path) {
  def pem: String = new String(Files.readAllBytes(certificate))
}
