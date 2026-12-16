package net.reactivecore.nativeio.http.message

import sttp.model.{Header, StatusCode}

import net.reactivecore.nativeio.http.HttpException

/**
 * Reads the header lines of a head or a trailer one by one.
 *
 * @param limit
 *   most bytes of all lines together, including their CRLF but not the final empty line
 */
private[message] final class HeaderLines(input: MessageInput, limit: Int) {
  private var remaining = limit

  /**
   * Reads the next header. Can be called again after an `InterruptedException` or a `SocketTimeoutException`.
   *
   * @return
   *   the header, or `None` at the empty line that ends the headers; not to be called again then
   * @throws HttpException
   *   when the line is malformed or exceeds the limit
   * @throws java.io.EOFException
   *   when the stream ends within the line
   */
  def next(): Option[Header] = {
    val longest = math.max(remaining - HeaderLines.LineEndLength, 0)
    val line    = input.readLine(longest, StatusCode.RequestHeaderFieldsTooLarge)
    remaining -= line.length + HeaderLines.LineEndLength
    Option.when(line.nonEmpty)(HeaderLines.parse(line))
  }
}

private[http] object HeaderLines {

  /** Length of CRLF. */
  private val LineEndLength = 2

  /**
   * Returns the header of a `name: value` line without its CRLF.
   *
   * @throws HttpException
   *   when the line is malformed
   */
  def parse(line: String): Header = {
    val colon = line.indexOf(':')
    val name  = line.take(colon)
    val value = Syntax.trim(line.drop(colon + 1))
    if (colon < 0 || !Syntax.isToken(name) || !Syntax.isFieldValue(value)) {
      throw new HttpException(StatusCode.BadRequest, "Malformed header line")
    }
    Header(name, value)
  }
}
