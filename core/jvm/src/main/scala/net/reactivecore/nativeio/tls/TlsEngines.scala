package net.reactivecore.nativeio.tls

import java.io.ByteArrayInputStream
import java.security.{GeneralSecurityException, KeyStore}
import java.security.cert.{CertificateFactory, X509Certificate}
import javax.net.ssl.{SNIHostName, SSLContext, SSLEngine, TrustManager, TrustManagerFactory, X509ExtendedTrustManager}
import scala.jdk.CollectionConverters._

import net.reactivecore.nativeio.{TlsException, TlsVerification}

/** Creates engines on `javax.net.ssl`. */
private[nativeio] object TlsEngines {

  private val Protocols = Array("TLSv1.3", "TLSv1.2")

  private lazy val systemContext: SSLContext   = context(trustManagers = null)
  private lazy val insecureContext: SSLContext = context(Array(AcceptAll))

  def client(serverName: ServerName, verification: TlsVerification): TlsEngine = {
    val context = verification match {
      case TlsVerification.System                   => systemContext
      case TlsVerification.TrustedCertificates(pem) => this.context(trusting(pem))
      case TlsVerification.InsecureAcceptAll        => insecureContext
    }
    val engine  = context.createSSLEngine(serverName.name, -1)
    engine.setUseClientMode(true)
    configure(engine, serverName, verification)
    new JavaTlsEngine(engine)
  }

  private def configure(engine: SSLEngine, serverName: ServerName, verification: TlsVerification): Unit = {
    val parameters = engine.getSSLParameters
    parameters.setProtocols(Protocols)
    parameters.setCipherSuites(engine.getEnabledCipherSuites.filter(isModern))
    if (!serverName.isIpAddress) {
      parameters.setServerNames(java.util.List.of(sentName(serverName.name)))
    }
    if (verification != TlsVerification.InsecureAcceptAll) {
      parameters.setEndpointIdentificationAlgorithm("HTTPS")
    }
    engine.setSSLParameters(parameters)
  }

  /**
   * Encodes the name sent to the server.
   *
   * @throws TlsException
   *   when `name` is not a valid host name
   */
  private def sentName(name: String): SNIHostName = {
    try {
      new SNIHostName(name)
    } catch {
      case e: IllegalArgumentException => throw new TlsException(s"Invalid server name: $name", e)
    }
  }

  /** Returns whether a cipher suite has forward secrecy and authenticated encryption. */
  private def isModern(suite: String): Boolean = {
    val forwardSecret = suite.startsWith("TLS_ECDHE_") || !suite.contains("_WITH_")
    forwardSecret && (suite.contains("_GCM_") || suite.contains("_CHACHA20_"))
  }

  private def context(trustManagers: Array[TrustManager]): SSLContext = {
    val context = SSLContext.getInstance("TLS")
    context.init(null, trustManagers, null)
    context
  }

  private def trusting(pem: String): Array[TrustManager] = {
    val store   = KeyStore.getInstance(KeyStore.getDefaultType)
    store.load(null, null)
    parse(pem).zipWithIndex.foreach { case (certificate, i) =>
      store.setCertificateEntry(s"certificate-$i", certificate)
    }
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm)
    factory.init(store)
    factory.getTrustManagers
  }

  private def parse(pem: String): List[X509Certificate] = {
    val certificates =
      try {
        val factory = CertificateFactory.getInstance("X.509")
        factory.generateCertificates(new ByteArrayInputStream(pem.getBytes("US-ASCII"))).asScala.toList
      } catch {
        case e: GeneralSecurityException => throw new TlsException("Invalid trusted certificates", e)
      }
    if (certificates.isEmpty) {
      throw new TlsException("No trusted certificates given")
    }
    certificates.collect { case certificate: X509Certificate => certificate }
  }

  /** Accepts every certificate. */
  private object AcceptAll extends X509ExtendedTrustManager {
    import java.net.Socket

    def checkClientTrusted(chain: Array[X509Certificate], authType: String): Unit                    = ()
    def checkClientTrusted(chain: Array[X509Certificate], authType: String, socket: Socket): Unit    = ()
    def checkClientTrusted(chain: Array[X509Certificate], authType: String, engine: SSLEngine): Unit = ()
    def checkServerTrusted(chain: Array[X509Certificate], authType: String): Unit                    = ()
    def checkServerTrusted(chain: Array[X509Certificate], authType: String, socket: Socket): Unit    = ()
    def checkServerTrusted(chain: Array[X509Certificate], authType: String, engine: SSLEngine): Unit = ()
    def getAcceptedIssuers: Array[X509Certificate]                                                   = Array.empty
  }
}
