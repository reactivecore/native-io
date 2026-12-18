package net.reactivecore.nativeio.http.multipart

import java.io.IOException

import sttp.model.{Header, HeaderNames, MediaType}

import net.reactivecore.nativeio.http.StrongRandom

/** Boundaries and `Content-Disposition` headers of multipart bodies, see RFC 2046 and RFC 7578. */
object Multipart {

  /** Most characters of a boundary. */
  val MaxBoundaryLength: Int = 70

  /** Random bytes in a boundary made by [[newBoundary]]. */
  private val NewBoundaryBytes = 16

  private val BoundarySymbols = "'()+_,-./:=? "

  /**
   * Returns the boundary of a multipart `Content-Type`.
   *
   * @param contentType
   *   the value of a `Content-Type` header
   * @return
   *   the boundary, or `None` when the type is not multipart or its boundary is missing or invalid
   */
  def boundary(contentType: String): Option[String] = {
    val mediaType = contentType.takeWhile(_ != ';').trim.toLowerCase
    val boundary  = {
      try {
        parameters(contentType).get("boundary")
      } catch {
        case _: MultipartException => None
      }
    }
    boundary.filter(value => mediaType.startsWith("multipart/") && isBoundary(value))
  }

  /**
   * Returns the boundary of the `Content-Type` in `headers`, and `headers` with it. A missing boundary is made up, a
   * missing type is `multipart/form-data`.
   */
  private[nativeio] def withBoundary(headers: Seq[Header]): (String, Seq[Header]) = {
    val declared = headers.find(_.is(HeaderNames.ContentType)).map(_.value)
    declared.flatMap(boundary) match {
      case Some(existing) => (existing, headers)
      case None           =>
        val added      = newBoundary()
        val mediaType  = declared.flatMap(MediaType.parse(_).toOption).getOrElse(MediaType.MultipartFormData)
        val parameters = mediaType.otherParameters.filterNot(_._1.equalsIgnoreCase("boundary"))
        val typed      = mediaType.copy(otherParameters = parameters + ("boundary" -> added))
        (added, headers.filterNot(_.is(HeaderNames.ContentType)) :+ Header.contentType(typed))
    }
  }

  /** Returns a new boundary of hexadecimal digits from a cryptographically strong random generator. */
  def newBoundary(): String = StrongRandom.bytes(NewBoundaryBytes).map(byte => f"${byte & 0xff}%02x").mkString

  /** Whether `text` is a valid boundary: 1 to 70 allowed characters, not ending in a space. */
  def isBoundary(text: String): Boolean = {
    text.nonEmpty && text.length <= MaxBoundaryLength && !text.endsWith(" ") &&
    text.forall(char => char.isLetterOrDigit && char < 0x80 || BoundarySymbols.contains(char))
  }

  /**
   * Returns the `Content-Disposition` header of a form field.
   *
   * @param name
   *   the name of the field
   * @param fileName
   *   the name of the file it holds, if any
   * @throws IllegalArgumentException
   *   when `name` or `fileName` contain control characters such as CR or LF
   */
  def formData(name: String, fileName: Option[String]): Header = {
    val file = fileName.fold("")(value => s"; filename=${quote(value)}")
    Header(HeaderNames.ContentDisposition, s"form-data; name=${quote(name)}$file")
  }

  /** Returns `text` as a quoted string, with `"` and `\` escaped. */
  private def quote(text: String): String = {
    require(!text.exists(char => char < ' ' || char == 0x7f), "Control characters are not allowed in a parameter")
    "\"" + text.flatMap(char => if (char == '"' || char == '\\') s"\\$char" else char.toString) + "\""
  }

  /**
   * Returns the parameters of a header value such as `form-data; name="a"`, without the part before the first `;`.
   *
   * @throws MultipartException
   *   when a parameter is malformed
   */
  private[multipart] def parameters(value: String): Map[String, String] = {
    new ParameterParser(value).parse()
  }
}

/**
 * Limits of a [[MultipartReader]].
 *
 * @param maxHeadBytes
 *   most bytes of the header lines of one part, from 1 to [[MultipartLimits.MaxHeadBytes]]
 * @param maxParts
 *   most parts of one body, at least 1
 * @throws IllegalArgumentException
 *   when a limit is out of its range
 */
final case class MultipartLimits(
    maxHeadBytes: Int = MultipartLimits.DefaultMaxHeadBytes,
    maxParts: Int = MultipartLimits.DefaultMaxParts
) {
  require(maxHeadBytes >= 1 && maxHeadBytes <= MultipartLimits.MaxHeadBytes, s"Invalid maxHeadBytes: $maxHeadBytes")
  require(maxParts >= 1, s"Invalid maxParts: $maxParts")
}

/** Defaults and bounds of [[MultipartLimits]]. */
object MultipartLimits {

  /** Highest allowed `maxHeadBytes`. */
  val MaxHeadBytes: Int = 1024 * 1024

  /** Default most bytes of the header lines of one part. */
  val DefaultMaxHeadBytes: Int = 8 * 1024

  /** Default most parts of one body. */
  val DefaultMaxParts: Int = 1000
}

/** A malformed multipart body, or one above a [[MultipartLimits]]. */
final class MultipartException(message: String) extends IOException(message)
