package net.reactivecore.nativeio.tls

import net.reactivecore.nativeio.Resolver

/** The name a server's certificate must be issued for. */
private[nativeio] case class ServerName(name: String, isIpAddress: Boolean)

private[nativeio] object ServerName {

  /** Parses a host name or an IP address; an IPv6 address may have brackets. */
  def parse(name: String): ServerName = {
    require(name.nonEmpty, "Server name must not be empty")
    if (Resolver.isIpLiteral(name)) {
      ServerName(name.stripPrefix("[").stripSuffix("]"), isIpAddress = true)
    } else {
      ServerName(name, isIpAddress = false)
    }
  }
}
