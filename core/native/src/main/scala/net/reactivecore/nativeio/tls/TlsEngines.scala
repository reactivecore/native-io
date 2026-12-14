package net.reactivecore.nativeio.tls

import scala.scalanative.meta.LinktimeInfo

import net.reactivecore.nativeio.TlsVerification
import net.reactivecore.nativeio.tls.apple.SecureTransportEngine
import net.reactivecore.nativeio.tls.openssl.OpenSslEngine

private[nativeio] object TlsEngines {

  /** Creates an engine on the TLS library of the system: Secure Transport on macOS, OpenSSL elsewhere. */
  def client(serverName: ServerName, verification: TlsVerification): TlsEngine = {
    if (LinktimeInfo.isApple) {
      SecureTransportEngine.client(serverName, verification)
    } else {
      OpenSslEngine.client(serverName, verification)
    }
  }
}
