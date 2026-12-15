package net.reactivecore.nativeio.tapir

import sttp.shared.Identity
import sttp.tapir.server.interceptor.{CustomiseInterceptors, Interceptor}
import sttp.tapir.server.interceptor.log.DefaultServerLog

/**
 * Configures how a [[TapirHandler]] answers requests.
 *
 * @param interceptors
 *   tapir's interceptors, such as logging, error handling, metrics and CORS; the first one runs first
 */
final case class TapirServerOptions(interceptors: List[Interceptor[Identity]]) {

  /** Returns these options with `interceptor` running before the others. */
  def prependInterceptor(interceptor: Interceptor[Identity]): TapirServerOptions = {
    copy(interceptors = interceptor :: interceptors)
  }

  /** Returns these options with `interceptor` running after the others. */
  def appendInterceptor(interceptor: Interceptor[Identity]): TapirServerOptions = {
    copy(interceptors = interceptors :+ interceptor)
  }
}

object TapirServerOptions {

  /** Prints exceptions of the server logic to stderr and logs nothing else. */
  val defaultServerLog: DefaultServerLog[Identity] = DefaultServerLog[Identity](
    doLogWhenReceived = _ => (),
    doLogWhenHandled = (_, _) => (),
    doLogAllDecodeFailures = (_, _) => (),
    doLogExceptions = (message, failure) => {
      System.err.println(message)
      failure.printStackTrace()
    },
    noLog = ()
  )

  /** Returns tapir's builder of interceptors, starting from the defaults with [[defaultServerLog]]. */
  def customiseInterceptors: CustomiseInterceptors[Identity, TapirServerOptions] = {
    CustomiseInterceptors[Identity, TapirServerOptions](createOptions = customised => {
      TapirServerOptions(customised.interceptors)
    }).serverLog(defaultServerLog)
  }

  /** tapir's default interceptors, with [[defaultServerLog]]. */
  val default: TapirServerOptions = customiseInterceptors.options
}
