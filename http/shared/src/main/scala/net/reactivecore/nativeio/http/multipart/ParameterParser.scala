package net.reactivecore.nativeio.http.multipart

/**
 * Reads the parameters of a header value such as `form-data; name="a"; filename=b.txt`: what follows the first `;`, as
 * tokens or quoted strings; names are lower case.
 */
private[multipart] final class ParameterParser(value: String) {
  // Index of the next character to read
  private var position = value.indexOf(';') match {
    case -1    => value.length
    case index => index
  }

  /**
   * Returns the parameters by their lower-case names.
   *
   * @throws MultipartException
   *   when a parameter is malformed or occurs twice
   */
  def parse(): Map[String, String] = {
    var parameters = Map.empty[String, String]
    while (position < value.length) {
      expect(';')
      skipBlanks()
      if (position < value.length) {
        val name = token().toLowerCase
        expect('=')
        val text = if (peek == '"') quoted() else token()
        if (parameters.contains(name)) {
          fail(s"Parameter $name occurs twice")
        }
        parameters += name -> text
        skipBlanks()
      }
    }
    parameters
  }

  private def token(): String = {
    val start = position
    while (position < value.length && isTokenChar(value(position))) {
      position += 1
    }
    if (position == start) {
      fail("Missing token")
    }
    value.substring(start, position)
  }

  private def quoted(): String = {
    val text = new StringBuilder()
    expect('"')
    while (peek != '"') {
      if (position >= value.length) {
        fail("Unterminated quoted string")
      }
      if (peek == '\\' && position + 1 < value.length && ParameterParser.Escaped.contains(value(position + 1))) {
        position += 1
      }
      if (position < value.length) {
        text.append(value(position))
        position += 1
      }
    }
    position += 1
    text.toString
  }

  private def expect(char: Char): Unit = {
    if (peek != char) {
      fail(s"Expected '$char'")
    }
    position += 1
  }

  private def skipBlanks(): Unit = {
    while (peek == ' ' || peek == '\t') {
      position += 1
    }
  }

  /** The next character, or NUL at the end. */
  private def peek: Char = if (position < value.length) value(position) else 0.toChar

  private def isTokenChar(char: Char): Boolean = {
    char > ' ' && char < 0x7f && !ParameterParser.Separators.contains(char)
  }

  private def fail(problem: String): Nothing = {
    throw new MultipartException(s"Malformed parameters, $problem: $value")
  }
}

private object ParameterParser {

  /** Characters that end a token. */
  private val Separators = "()<>@,;:\\\"/[]?={}"

  /** Characters a backslash escapes in a quoted string; before others, a backslash stands for itself. */
  private val Escaped = "\"\\"
}
