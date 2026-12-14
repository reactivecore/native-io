package net.reactivecore.nativeio.http.message

import sttp.model.{Header, HeaderNames, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, HttpLimits, HttpVersion, RequestHead, ResponseHead}

/** Reads start lines and headers. All methods throw [[HttpException]] and `EOFException`. */
private[http] object HeadReader {

  /**
   * Reads a request line, skipping one empty line before it.
   *
   * @return
   *   the head without headers, or `None` when the stream ends before the request line
   */
  def readRequestLine(input: MessageInput, limits: HttpLimits): Option[RequestHead] = {
    if (input.atEnd()) {
      None
    } else {
      val line = input.readLine(limits.maxStartLine, StatusCode.UriTooLong)
      if (line.nonEmpty) {
        Some(parseRequestLine(line))
      } else if (input.atEnd()) {
        None
      } else {
        Some(parseRequestLine(input.readLine(limits.maxStartLine, StatusCode.UriTooLong)))
      }
    }
  }

  /** Reads the headers of the request that starts with `requestLine`. */
  def readRequestHeaders(requestLine: RequestHead, input: MessageInput, limits: HttpLimits): RequestHead = {
    val head  = requestLine.copy(headers = readHeaders(input, limits))
    val hosts = head.headers(HeaderNames.Host).size
    if (hosts > 1 || (hosts == 0 && head.version == HttpVersion.Http11)) {
      refuse(s"$hosts Host headers")
    }
    head
  }

  /** Reads the head of a response. */
  def readResponse(input: MessageInput, limits: HttpLimits): ResponseHead = {
    val line = input.readLine(limits.maxStartLine, StatusCode.BadRequest)
    line.split(" ", 3) match {
      case Array(version, status, _*) if status.length == 3 && Syntax.isDigits(status) && status.head != '0' =>
        ResponseHead(StatusCode(status.toInt), readHeaders(input, limits), parseVersion(version))
      case _                                                                                                 => refuse("Malformed status line")
    }
  }

  /** Reads one header line of at most `limit` bytes including CRLF; an empty line is always allowed. */
  def readHeaderLine(input: MessageInput, limit: Int): String = {
    input.readLine(math.max(limit - LineEndLength, 0), StatusCode.RequestHeaderFieldsTooLarge)
  }

  /** Returns the number of bytes `line` takes in a message. */
  def lineSize(line: String): Int = line.length + LineEndLength

  /** Returns the header in `line`. */
  def parseHeader(line: String): Header = {
    val colon = line.indexOf(':')
    val name  = line.take(colon)
    val value = Syntax.trim(line.drop(colon + 1))
    if (colon < 0 || !Syntax.isToken(name) || !Syntax.isFieldValue(value)) {
      refuse("Malformed header line")
    }
    Header(name, value)
  }

  private def readHeaders(input: MessageInput, limits: HttpLimits): Seq[Header] = {
    val headers   = Seq.newBuilder[Header]
    var remaining = limits.maxHeaders
    var line      = readHeaderLine(input, remaining)
    while (line.nonEmpty) {
      headers += parseHeader(line)
      remaining -= lineSize(line)
      line = readHeaderLine(input, remaining)
    }
    headers.result()
  }

  private def parseRequestLine(line: String): RequestHead = {
    line.split(" ", -1) match {
      case Array(method, target, version) if Syntax.isToken(method) && Syntax.isTarget(Method(method), target) =>
        RequestHead(Method(method), target, version = parseVersion(version))
      case _                                                                                                   => refuse("Malformed request line")
    }
  }

  private def parseVersion(text: String): HttpVersion = {
    HttpVersion.values.find(_.text == text).getOrElse {
      if (text.matches("HTTP/[0-9]\\.[0-9]")) {
        throw new HttpException(StatusCode.HttpVersionNotSupported, s"Unsupported version $text")
      }
      refuse("Malformed version")
    }
  }

  private def refuse(message: String): Nothing = throw new HttpException(StatusCode.BadRequest, message)

  /** Length of CRLF. */
  private val LineEndLength = 2
}
