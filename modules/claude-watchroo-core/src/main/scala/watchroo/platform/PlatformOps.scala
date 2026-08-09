package watchroo.platform

import watchroo.domain.Pid

import scala.scalanative.libc.errno as cerrno
import scala.scalanative.posix.errno as perrno
import scala.scalanative.posix.signal

/** The only file in the codebase allowed to import scala.scalanative.*. */
object PlatformOps {

  /** kill(pid, 0) probes liveness without sending a signal; EPERM means the process exists but belongs to another user,
    * which still counts as alive.
    */
  def isPidAlive(pid: Pid): Boolean = {
    val result = signal.kill(pid.value, 0)
    result == 0 || cerrno.errno == perrno.EPERM
  }
}
