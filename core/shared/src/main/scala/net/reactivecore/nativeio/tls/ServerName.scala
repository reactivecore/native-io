package net.reactivecore.nativeio.tls

import net.reactivecore.nativeio.Resolver

/** The name a server's certificate must be issued for; never empty. */
private[nativeio] case class ServerName(name: String, isIpAddress: Boolean) {
  require(name.nonEmpty, "Server name must not be empty")
}

private[nativeio] object ServerName {

  /** Parses a host name or an IP address, without the brackets and scope of an address and the last dot of a name. */
  def parse(name: String): ServerName = {
    if (Resolver.isIpLiteral(name)) {
      ServerName(name.stripPrefix("[").stripSuffix("]").takeWhile(_ != '%'), isIpAddress = true)
    } else {
      ServerName(name.stripSuffix("."), isIpAddress = false)
    }
  }
}
