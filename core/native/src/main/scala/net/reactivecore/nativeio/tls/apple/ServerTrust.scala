package net.reactivecore.nativeio.tls.apple

import java.util.Base64

import scala.scalanative.unsafe._

import net.reactivecore.nativeio.{TlsException, TlsVerification}
import net.reactivecore.nativeio.tls.ServerName
import net.reactivecore.nativeio.tls.apple.CoreFoundation._
import net.reactivecore.nativeio.tls.apple.SecurityFramework._

/** Checks the certificate of a server for `serverName`. */
private[apple] final class ServerTrust(serverName: ServerName, verification: TlsVerification) {
  private val authorities: Option[List[Array[Byte]]] = verification match {
    case TlsVerification.TrustedCertificates(pem) => Some(ServerTrust.parse(pem))
    case _                                        => None
  }

  /**
   * Checks the certificate the server sent on `context`.
   *
   * @throws TlsException
   *   when the certificate is not accepted
   */
  def check(context: SSLContextRef): Unit = {
    if (verification != TlsVerification.InsecureAcceptAll) {
      val result = stackalloc[SecTrustRef]()
      CoreFoundation.check(SSLCopyPeerTrust(context, result), "Reading the certificate of the server")
      using(!result, "Reading the certificate of the server")(evaluate)
    }
  }

  private def evaluate(trust: SecTrustRef): Unit = {
    usingString(serverName.name) { name =>
      using(SecPolicyCreateSSL(true, name), "Creating the certificate policy") { policy =>
        CoreFoundation.check(SecTrustSetPolicies(trust, policy), "Setting the certificate policy")
      }
    }
    CoreFoundation.check(SecTrustSetNetworkFetchAllowed(trust, false), "Configuring the certificate check")
    authorities.foreach(trustOnly(trust, _))
    val error = stackalloc[CFTypeRef]()
    !error = null
    if (!SecTrustEvaluateWithError(trust, error)) {
      val message =
        if (!error == null) "unknown error" else using(!error, "")(e => takeString(CFErrorCopyDescription(e)))
      throw new TlsException(s"Certificate rejected: $message")
    }
  }

  private def trustOnly(trust: SecTrustRef, certificates: List[Array[Byte]]): Unit = {
    using(CFArrayCreateMutable(null, 0.toSize, kCFTypeArrayCallBacks), "Creating an array") { array =>
      certificates.foreach { bytes =>
        using(CFDataCreate(null, bytes.at(0), bytes.length.toSize), "Copying a trusted certificate") { data =>
          using(SecCertificateCreateWithData(null, data), "Reading a trusted certificate") { certificate =>
            CFArrayAppendValue(array, certificate)
          }
        }
      }
      CoreFoundation.check(SecTrustSetAnchorCertificates(trust, array), "Setting the trusted certificates")
      CoreFoundation.check(SecTrustSetAnchorCertificatesOnly(trust, true), "Setting the trusted certificates")
    }
  }
}

private object ServerTrust {
  private val Certificate = "(?s)-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----".r

  /**
   * Returns the certificates of `pem` in binary form.
   *
   * @throws TlsException
   *   when `pem` holds no certificate
   */
  private def parse(pem: String): List[Array[Byte]] = {
    val certificates =
      try {
        Certificate.findAllMatchIn(pem).map(found => Base64.getMimeDecoder.decode(found.group(1))).toList
      } catch {
        case e: IllegalArgumentException => throw new TlsException("Invalid trusted certificates", e)
      }
    if (certificates.isEmpty || certificates.exists(_.isEmpty)) {
      throw new TlsException("No trusted certificates given")
    }
    certificates
  }
}
