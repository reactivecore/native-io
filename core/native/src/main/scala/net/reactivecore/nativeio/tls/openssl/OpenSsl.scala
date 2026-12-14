package net.reactivecore.nativeio.tls.openssl

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Functions of libssl and libcrypto, version 3; see https://docs.openssl.org/master/man3/. */
@link("ssl")
@link("crypto")
@extern
private[openssl] object OpenSsl {
  type SSL_CTX           = Ptr[Byte]
  type SSL               = Ptr[Byte]
  type BIO               = Ptr[Byte]
  type X509              = Ptr[Byte]
  type X509_STORE        = Ptr[Byte]
  type X509_VERIFY_PARAM = Ptr[Byte]

  def TLS_client_method(): Ptr[Byte]                                                          = extern
  def SSL_CTX_new(method: Ptr[Byte]): SSL_CTX                                                 = extern
  def SSL_CTX_free(context: SSL_CTX): Unit                                                    = extern
  def SSL_CTX_ctrl(context: SSL_CTX, command: CInt, number: CLong, pointer: Ptr[Byte]): CLong = extern
  def SSL_CTX_set_options(context: SSL_CTX, options: CUnsignedLongLong): CUnsignedLongLong    = extern
  def SSL_CTX_set_cipher_list(context: SSL_CTX, ciphers: CString): CInt                       = extern
  def SSL_CTX_set_verify(context: SSL_CTX, mode: CInt, callback: Ptr[Byte]): Unit             = extern
  def SSL_CTX_set_default_verify_paths(context: SSL_CTX): CInt                                = extern
  def SSL_CTX_get_cert_store(context: SSL_CTX): X509_STORE                                    = extern

  def SSL_new(context: SSL_CTX): SSL                                              = extern
  def SSL_free(ssl: SSL): Unit                                                    = extern
  def SSL_set_bio(ssl: SSL, input: BIO, output: BIO): Unit                        = extern
  def SSL_set_connect_state(ssl: SSL): Unit                                       = extern
  def SSL_ctrl(ssl: SSL, command: CInt, number: CLong, pointer: Ptr[Byte]): CLong = extern
  def SSL_get0_param(ssl: SSL): X509_VERIFY_PARAM                                 = extern
  def SSL_do_handshake(ssl: SSL): CInt                                            = extern
  def SSL_read(ssl: SSL, buffer: Ptr[Byte], length: CInt): CInt                   = extern
  def SSL_write(ssl: SSL, buffer: Ptr[Byte], length: CInt): CInt                  = extern
  def SSL_shutdown(ssl: SSL): CInt                                                = extern
  def SSL_get_error(ssl: SSL, result: CInt): CInt                                 = extern
  def SSL_version(ssl: SSL): CInt                                                 = extern
  def SSL_get_verify_mode(ssl: SSL): CInt                                         = extern
  def SSL_get_verify_result(ssl: SSL): CLong                                      = extern

  def BIO_s_mem(): Ptr[Byte]                                     = extern
  def BIO_new(method: Ptr[Byte]): BIO                            = extern
  def BIO_new_mem_buf(buffer: Ptr[Byte], length: CInt): BIO      = extern
  def BIO_free(bio: BIO): CInt                                   = extern
  def BIO_read(bio: BIO, buffer: Ptr[Byte], length: CInt): CInt  = extern
  def BIO_write(bio: BIO, buffer: Ptr[Byte], length: CInt): CInt = extern
  def BIO_ctrl_pending(bio: BIO): CSize                          = extern

  def PEM_read_bio_X509(bio: BIO, target: Ptr[Byte], callback: Ptr[Byte], argument: Ptr[Byte]): X509 = extern
  def X509_free(certificate: X509): Unit                                                             = extern
  def X509_STORE_add_cert(store: X509_STORE, certificate: X509): CInt                                = extern
  def X509_STORE_set_flags(store: X509_STORE, flags: CUnsignedLong): CInt                            = extern
  def X509_verify_cert_error_string(result: CLong): CString                                          = extern
  def X509_VERIFY_PARAM_set_hostflags(param: X509_VERIFY_PARAM, flags: CUnsignedInt): Unit           = extern
  def X509_VERIFY_PARAM_set1_host(param: X509_VERIFY_PARAM, name: CString, length: CSize): CInt      = extern
  def X509_VERIFY_PARAM_set1_ip_asc(param: X509_VERIFY_PARAM, address: CString): CInt                = extern

  def ERR_clear_error(): Unit                                                         = extern
  def ERR_get_error(): CUnsignedLong                                                  = extern
  def ERR_error_string_n(code: CUnsignedLong, buffer: Ptr[Byte], length: CSize): Unit = extern
}

/** Constants of OpenSSL's `ssl.h`, `tls1.h` and `x509v3.h`, where they are macros. */
private[openssl] object OpenSslConstants {
  val SSL_CTRL_SET_TLSEXT_HOSTNAME: Int         = 55
  val SSL_CTRL_SET_MIN_PROTO_VERSION: Int       = 123
  val TLSEXT_NAMETYPE_host_name: Int            = 0
  val TLS1_2_VERSION: Int                       = 0x0303
  val SSL_OP_NO_RENEGOTIATION: Long             = 1L << 30
  val SSL_VERIFY_NONE: Int                      = 0
  val SSL_VERIFY_PEER: Int                      = 1
  val SSL_ERROR_WANT_READ: Int                  = 2
  val SSL_ERROR_ZERO_RETURN: Int                = 6
  val X509_CHECK_FLAG_NO_PARTIAL_WILDCARDS: Int = 4
  val X509_V_FLAG_PARTIAL_CHAIN: CUnsignedLong  = 0x80000.toUSize

  /** Error code at the end of PEM data: library `ERR_LIB_PEM` (9), reason `PEM_R_NO_START_LINE` (108). */
  val PEM_NO_START_LINE: CUnsignedLong = ((9 << 23) | 108).toUSize
}
