package net.reactivecore.nativeio.poll

import scala.scalanative.meta.LinktimeInfo

private[nativeio] object NativePolling {

  /** Most notifications one poll reports. */
  val MaxEvents: Int = 256

  /** Creates the backend of the operating system: epoll on Linux, kqueue elsewhere. */
  def backend(): PollBackend[Int] = {
    if (LinktimeInfo.isLinux) new EpollBackend() else new KqueueBackend()
  }
}
