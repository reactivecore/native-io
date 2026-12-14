package net.reactivecore.nativeio.http.message

import sttp.model.Method

/** The character rules of [[https://www.rfc-editor.org/rfc/rfc9110 RFC 9110]] and RFC 9112. */
private[http] object Syntax {

  /** Whether `text` is a token, such as a method or a header name. */
  def isToken(text: String): Boolean = text.nonEmpty && text.forall(isTokenChar)

  /** Whether `text` is allowed as a header value. */
  def isFieldValue(text: String): Boolean = text.forall { char =>
    char == '\t' || (char >= ' ' && char <= 0xff && char != Delete)
  }

  /** Whether `target` is a path, a URI, `*` or, for `CONNECT`, an authority. */
  def isTarget(method: Method, target: String): Boolean = {
    val known = target.startsWith("/") || UriPattern.matches(target) || target == "*" || method == Method.CONNECT
    known && target.nonEmpty && target.forall(char => char > ' ' && char < Delete)
  }

  /** Whether `text` consists of one or more decimal digits. */
  def isDigits(text: String): Boolean = text.nonEmpty && text.forall(isDigit)

  def isHexDigit(char: Char): Boolean = {
    isDigit(char) || (char >= 'a' && char <= 'f') || (char >= 'A' && char <= 'F')
  }

  /** Removes spaces and tabs around `text`. */
  def trim(text: String): String = {
    val start = text.indexWhere(!isBlank(_))
    if (start < 0) "" else text.substring(start, text.lastIndexWhere(!isBlank(_)) + 1)
  }

  private def isBlank(char: Char): Boolean = char == ' ' || char == '\t'

  /** Splits the values of a list header at the commas; elements are trimmed and in lower case. */
  def listElements(values: Seq[String]): Seq[String] = {
    values.flatMap(_.split(",", -1)).map(element => trim(element).toLowerCase)
  }

  private def isTokenChar(char: Char): Boolean = {
    (char >= 'a' && char <= 'z') || (char >= 'A' && char <= 'Z') || isDigit(char) || TokenSymbols.indexOf(char) >= 0
  }

  private def isDigit(char: Char): Boolean = char >= '0' && char <= '9'

  /** A URI with a scheme and an authority. */
  private val UriPattern = "[A-Za-z][A-Za-z0-9+.-]*://.*".r

  /** The characters of a token besides letters and digits. */
  private val TokenSymbols = "!#$%&'*+-.^_`|~"

  /** The control character DEL. */
  private val Delete = 0x7f
}
