package net.reactivecore.nativeio.http.message

import sttp.model.{Header, HeaderNames, Method, StatusCode}

import net.reactivecore.nativeio.http.{HttpException, HttpLimits, HttpVersion, RequestHead, ResponseHead}

/** Reads start lines and headers. All methods throw [[HttpException]] and `EOFException`. */
private[http] object HeadReader {

  /** Reads the head of a request, skipping one empty line before it; `None` when the stream ends before the head. */
  def readRequest(input: MessageInput, limits: HttpLimits): Option[RequestHead] = {
    if (input.atEnd()) {
      None
    } else {
      val line = input.readLine(limits.maxStartLine, StatusCode.UriTooLong)
      if (line.nonEmpty) {
        Some(parseRequest(line, input, limits))
      } else if (input.atEnd()) {
        None
      } else {
        Some(parseRequest(input.readLine(limits.maxStartLine, StatusCode.UriTooLong), input, limits))
      }
    }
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

  /** Reads header lines up to and including the empty line. */
  def readHeaders(input: MessageInput, limits: HttpLimits): Seq[Header] = {
    val headers   = Seq.newBuilder[Header]
    var remaining = limits.maxHeaders
    var line      = readHeaderLine(input, remaining)
    while (line.nonEmpty) {
      headers += parseHeader(line)
      remaining -= line.length + LineEndLength
      line = readHeaderLine(input, remaining)
    }
    headers.result()
  }

  /** Reads a line that takes at most `limit` bytes including CRLF; an empty line is always allowed. */
  private def readHeaderLine(input: MessageInput, limit: Int): String = {
    input.readLine(math.max(limit - LineEndLength, 0), StatusCode.RequestHeaderFieldsTooLarge)
  }

  private def parseRequest(line: String, input: MessageInput, limits: HttpLimits): RequestHead = {
    line.split(" ", -1) match {
      case Array(method, target, version)
          if Syntax.isToken(method) && Syntax.isTarget(method = Method(method), target = target) =>
        val parsedVersion = parseVersion(version)
        val head          = RequestHead(Method(method), target, readHeaders(input, limits), parsedVersion)
        checkHost(head)
        head
      case _ => refuse("Malformed request line")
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

  private def parseHeader(line: String): Header = {
    val colon = line.indexOf(':')
    val name  = line.take(colon)
    val value = Syntax.trim(line.drop(colon + 1))
    if (colon < 0 || !Syntax.isToken(name) || !Syntax.isFieldValue(value)) {
      refuse("Malformed header line")
    }
    Header(name, value)
  }

  private def checkHost(head: RequestHead): Unit = {
    val count = head.headers(HeaderNames.Host).size
    if (count > 1 || (count == 0 && head.version == HttpVersion.Http11)) {
      refuse(s"$count Host headers")
    }
  }

  private def refuse(message: String): Nothing = throw new HttpException(StatusCode.BadRequest, message)

  /** Length of CRLF. */
  private val LineEndLength = 2
}
