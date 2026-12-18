package net.reactivecore.nativeio.http.message

import sttp.model.Header

import net.reactivecore.nativeio.http.{RequestHead, ResponseHead}

/**
 * Writes start lines and headers. All methods throw `IllegalArgumentException` for invalid content, writing nothing.
 */
private[http] object HeadWriter {

  /** Returns the head of a request as text to write. */
  def renderRequest(head: RequestHead): String = {
    require(Syntax.isToken(head.method.method), "Invalid method")
    require(Syntax.isTarget(head.method, head.target), "Invalid request target")
    s"${head.method} ${head.target} ${head.version.text}\r\n${render(head.headers)}"
  }

  /** Writes the head of a response, with an empty reason phrase. */
  def writeResponse(output: MessageOutput, head: ResponseHead): Unit = {
    require(head.status.code >= MinStatus && head.status.code <= MaxStatus, "Invalid status code")
    output.writeText(s"${head.version.text} ${head.status.code} \r\n${render(head.headers)}")
  }

  /** Writes the chunk that ends a chunked body, with `trailers`. */
  def writeLastChunk(output: MessageOutput, trailers: Seq[Header]): Unit = output.writeText(s"0\r\n${render(trailers)}")

  private def render(headers: Seq[Header]): String = {
    headers.foreach { header =>
      require(Syntax.isToken(header.name), "Invalid header name")
      require(Syntax.isFieldValue(header.value), s"Invalid value of header ${header.name}")
    }
    headers.map(header => s"${header.name}: ${header.value}\r\n").mkString("", "", "\r\n")
  }

  /** Lowest status code of three digits. */
  private val MinStatus = 100

  /** Highest status code of three digits. */
  private val MaxStatus = 999
}
