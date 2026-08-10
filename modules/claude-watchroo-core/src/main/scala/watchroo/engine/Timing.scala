package watchroo.engine

import cats.effect.kernel.{Clock, Sync}
import cats.syntax.all.*

/** Stateless per-stage timer. Enabled, it brackets an action with `Clock.monotonic` and emits one stderr line per
  * sample (`watchroo-timing <monoMillis> <label> <micros>`); p50/p95 and per-tick counts are aggregated offline from
  * the captured stderr. Disabled, it is the identity.
  */
final class Timing[F[_]: Sync](enabled: Boolean) {
  def time[A](label: String)(fa: F[A]): F[A] =
    if (!enabled) fa
    else {
      for {
        start <- Clock[F].monotonic
        a     <- fa
        end   <- Clock[F].monotonic
        _     <- Sync[F].delay(System.err.println(s"watchroo-timing ${end.toMillis} $label ${(end - start).toMicros}"))
      } yield a
    }
}
