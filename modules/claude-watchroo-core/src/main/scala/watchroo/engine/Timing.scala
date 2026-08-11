package watchroo.engine

import cats.Monad
import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*
import effectie.time.TimeSource

/** Stateless per-stage timer. Enabled, it brackets an action with `TimeSource.monotonic` and emits one stderr line per
  * sample (`watchroo-timing <monoMillis> <label> <micros>`); p50/p95 and per-tick counts are aggregated offline from
  * the captured stderr. Disabled, it is the identity.
  */
final class Timing[F[_]: {Fx, Monad, TimeSource}](enabled: Boolean) {
  def time[A](label: String)(fa: F[A]): F[A] =
    if (!enabled) fa
    else {
      for {
        start <- TimeSource[F].monotonic
        a     <- fa
        end   <- TimeSource[F].monotonic
        _     <- putErrStrLn[F](s"watchroo-timing ${end.toMillis} $label ${(end - start).toMicros}")
      } yield a
    }
}
