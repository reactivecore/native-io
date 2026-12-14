package net.reactivecore.nativeio.tls.apple

import scala.scalanative.posix.dlfcn
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/**
 * Functions of Apple's Security framework and of Core Foundation, loaded at runtime.
 *
 * See https://developer.apple.com/documentation/security/secure-transport.
 */
private[apple] object SecurityFramework {
  type SSLContextRef = Ptr[Byte]
  type SecTrustRef   = Ptr[Byte]
  type CFTypeRef     = Ptr[Byte]
  type OSStatus      = CInt

  /** Transfers up to the given count of bytes between the buffer and the connection, and stores the actual count. */
  type SSLTransfer = CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[CSize], OSStatus]

  private val library: CVoidPtr =
    dlfcn.dlopen(c"/System/Library/Frameworks/Security.framework/Security", dlfcn.RTLD_NOW)

  val SSLCreateContext         =
    CFuncPtr.fromPtr[CFuncPtr3[CFTypeRef, CInt, CInt, SSLContextRef]](symbol(c"SSLCreateContext"))
  val SSLSetIOFuncs            =
    CFuncPtr.fromPtr[CFuncPtr3[SSLContextRef, SSLTransfer, SSLTransfer, OSStatus]](symbol(c"SSLSetIOFuncs"))
  val SSLSetConnection         =
    CFuncPtr.fromPtr[CFuncPtr2[SSLContextRef, Ptr[Byte], OSStatus]](symbol(c"SSLSetConnection"))
  val SSLSetPeerDomainName     =
    CFuncPtr.fromPtr[CFuncPtr3[SSLContextRef, CString, CSize, OSStatus]](symbol(c"SSLSetPeerDomainName"))
  val SSLSetProtocolVersionMin =
    CFuncPtr.fromPtr[CFuncPtr2[SSLContextRef, CInt, OSStatus]](symbol(c"SSLSetProtocolVersionMin"))
  val SSLSetEnabledCiphers     =
    CFuncPtr.fromPtr[CFuncPtr3[SSLContextRef, Ptr[CUnsignedShort], CSize, OSStatus]](symbol(c"SSLSetEnabledCiphers"))
  val SSLSetSessionOption      =
    CFuncPtr.fromPtr[CFuncPtr3[SSLContextRef, CInt, CBool, OSStatus]](symbol(c"SSLSetSessionOption"))
  val SSLHandshake             = CFuncPtr.fromPtr[CFuncPtr1[SSLContextRef, OSStatus]](symbol(c"SSLHandshake"))
  val SSLRead                  =
    CFuncPtr.fromPtr[CFuncPtr4[SSLContextRef, Ptr[Byte], CSize, Ptr[CSize], OSStatus]](symbol(c"SSLRead"))
  val SSLWrite                 =
    CFuncPtr.fromPtr[CFuncPtr4[SSLContextRef, Ptr[Byte], CSize, Ptr[CSize], OSStatus]](symbol(c"SSLWrite"))
  val SSLClose                 = CFuncPtr.fromPtr[CFuncPtr1[SSLContextRef, OSStatus]](symbol(c"SSLClose"))
  val SSLGetSessionState       =
    CFuncPtr.fromPtr[CFuncPtr2[SSLContextRef, Ptr[CInt], OSStatus]](symbol(c"SSLGetSessionState"))
  val SSLCopyPeerTrust         =
    CFuncPtr.fromPtr[CFuncPtr2[SSLContextRef, Ptr[SecTrustRef], OSStatus]](symbol(c"SSLCopyPeerTrust"))

  val SecTrustSetPolicies               =
    CFuncPtr.fromPtr[CFuncPtr2[SecTrustRef, CFTypeRef, OSStatus]](symbol(c"SecTrustSetPolicies"))
  val SecTrustSetAnchorCertificates     =
    CFuncPtr.fromPtr[CFuncPtr2[SecTrustRef, CFTypeRef, OSStatus]](symbol(c"SecTrustSetAnchorCertificates"))
  val SecTrustSetAnchorCertificatesOnly =
    CFuncPtr.fromPtr[CFuncPtr2[SecTrustRef, CBool, OSStatus]](symbol(c"SecTrustSetAnchorCertificatesOnly"))
  val SecTrustSetNetworkFetchAllowed    =
    CFuncPtr.fromPtr[CFuncPtr2[SecTrustRef, CBool, OSStatus]](symbol(c"SecTrustSetNetworkFetchAllowed"))
  val SecTrustEvaluateWithError         =
    CFuncPtr.fromPtr[CFuncPtr2[SecTrustRef, Ptr[CFTypeRef], CBool]](symbol(c"SecTrustEvaluateWithError"))
  val SecPolicyCreateSSL                =
    CFuncPtr.fromPtr[CFuncPtr2[CBool, CFTypeRef, CFTypeRef]](symbol(c"SecPolicyCreateSSL"))
  val SecCertificateCreateWithData      =
    CFuncPtr.fromPtr[CFuncPtr2[CFTypeRef, CFTypeRef, CFTypeRef]](symbol(c"SecCertificateCreateWithData"))
  val SecCopyErrorMessageString         =
    CFuncPtr.fromPtr[CFuncPtr2[OSStatus, Ptr[Byte], CFTypeRef]](symbol(c"SecCopyErrorMessageString"))

  val CFRelease                 = CFuncPtr.fromPtr[CFuncPtr1[CFTypeRef, Unit]](symbol(c"CFRelease"))
  val CFDataCreate              =
    CFuncPtr.fromPtr[CFuncPtr3[CFTypeRef, Ptr[Byte], CSSize, CFTypeRef]](symbol(c"CFDataCreate"))
  val CFArrayCreateMutable      =
    CFuncPtr.fromPtr[CFuncPtr3[CFTypeRef, CSSize, Ptr[Byte], CFTypeRef]](symbol(c"CFArrayCreateMutable"))
  val CFArrayAppendValue        =
    CFuncPtr.fromPtr[CFuncPtr2[CFTypeRef, CFTypeRef, Unit]](symbol(c"CFArrayAppendValue"))
  val CFStringCreateWithCString =
    CFuncPtr.fromPtr[CFuncPtr3[CFTypeRef, CString, CUnsignedInt, CFTypeRef]](symbol(c"CFStringCreateWithCString"))
  val CFStringGetCString        =
    CFuncPtr.fromPtr[CFuncPtr4[CFTypeRef, CString, CSSize, CUnsignedInt, CBool]](symbol(c"CFStringGetCString"))
  val CFErrorCopyDescription    =
    CFuncPtr.fromPtr[CFuncPtr1[CFTypeRef, CFTypeRef]](symbol(c"CFErrorCopyDescription"))

  /** Makes an array retain its elements. */
  val kCFTypeArrayCallBacks: Ptr[Byte] = symbol(c"kCFTypeArrayCallBacks").asInstanceOf[Ptr[Byte]]

  val kSSLClientSide: CInt                     = 1
  val kSSLStreamType: CInt                     = 0
  val kTLSProtocol12: CInt                     = 8
  val kSSLClosed: CInt                         = 3
  val kSSLSessionOptionBreakOnServerAuth: CInt = 0
  val kCFStringEncodingUTF8: CUnsignedInt      = 0x08000100.toUInt

  val errSecSuccess: OSStatus           = 0
  val errSSLWouldBlock: OSStatus        = -9803
  val errSSLClosedGraceful: OSStatus    = -9805
  val errSSLPeerAuthCompleted: OSStatus = -9841

  private def symbol(name: CString): CVoidPtr = {
    val address = if (library == null) null else dlfcn.dlsym(library, name)
    if (address == null) {
      throw new UnsatisfiedLinkError(s"Security framework: ${fromCString(dlfcn.dlerror())}")
    }
    address
  }
}
