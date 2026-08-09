package watchroo.engine

import java.util.concurrent.atomic.AtomicReference

/** Synchronous handoff point between the cats-effect engine (writer) and the layoutz Elm loop (reader). Snapshots are
  * immutable, so a plain atomic reference is race-free.
  */
final class StateBridge private (underlying: AtomicReference[DashboardSnapshot]) {
  def publish(snapshot: DashboardSnapshot): Unit = underlying.set(snapshot)

  def current: DashboardSnapshot = underlying.get()
}

object StateBridge {
  def create(initial: DashboardSnapshot): StateBridge = new StateBridge(new AtomicReference(initial))
}
