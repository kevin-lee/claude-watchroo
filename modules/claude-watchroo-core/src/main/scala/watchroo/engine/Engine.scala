package watchroo.engine

import cats.effect.kernel.{Async, Ref, Resource}
import cats.effect.syntax.spawn.*
import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*
import effectie.time.TimeSource
import fs2.Stream
import fs2.concurrent.SignallingRef
import watchroo.data.*
import watchroo.domain.*
import watchroo.platform.PlatformOps

import java.time.Instant
import scala.concurrent.duration.FiniteDuration

final case class EngineConfig(
  tailInterval: FiniteDuration,
  registryInterval: FiniteDuration,
  staleSeconds: Int,
  contextWindowOverrides: Map[String, Long],
  timingMode: TimingMode
)

/** Pure path-cache update decisions, extracted for property testing. Retention: an entry survives iff its id appears
  * in the registry read just completed (alive or dead) or still has a view. Existing entries win over re-resolved
  * ones, so a resolution is performed at most once per id while the id stays retained.
  */
object PathsCache {
  def update(
    previous: Map[SessionId, KnownPaths],
    resolved: Map[SessionId, KnownPaths],
    viewIds: Set[SessionId]
  ): Map[SessionId, KnownPaths] =
    (resolved ++ previous).filter { case (id, _) => resolved.contains(id) || viewIds.contains(id) }
}

/** Pure registry-diff decisions, extracted for property testing. */
object RegistryDiff {
  final case class Decision(toSpawn: List[LiveSessionMeta], toStop: Set[SessionId])

  def diff(current: Set[SessionId], registry: List[LiveSessionMeta]): Decision = {
    val alive    = registry.filter(_.liveness.isAlive)
    val aliveIds = alive.map(_.sessionId).toSet
    Decision(
      toSpawn = alive.filterNot(meta => current.contains(meta.sessionId)),
      toStop = current -- aliveIds
    )
  }
}

object Engine {
  private val EndedPruneSeconds = 10L
  private val DiagnosticsLimit  = 50

  def resource[F[*]: {Fx, Async, TimeSource}](cfg: EngineConfig, paths: ClaudePaths): Resource[F, StateBridge] =
    Resource.eval(TimeSource[F].currentTime()).flatMap { now =>
      val bridge = StateBridge.create(DashboardSnapshot.empty(now))
      stream(cfg, paths, bridge).compile.drain.background.as(bridge)
    }

  def stream[F[*]: {Fx, Async, TimeSource}](
    cfg: EngineConfig,
    paths: ClaudePaths,
    bridge: StateBridge
  ): Stream[F, Nothing] = {
    val pidLiveness: Pid => F[Liveness] = pid => effectOf[F](PlatformOps.pidLiveness(pid))
    val timing                          = new Timing[F](cfg.timingMode)
    Stream
      .eval(
        (
          Ref.of[F, Map[SessionId, SessionView]](Map.empty),
          Ref.of[F, Vector[Diagnostic]](Vector.empty),
          Ref.of[F, Map[SessionId, SignallingRef[F, Boolean]]](Map.empty),
          Ref.of[F, Map[SessionId, KnownPaths]](Map.empty)
        ).tupled
      )
      .flatMap {
        case (viewsRef, diagRef, watchersRef, pathsRef) =>
          val control: Stream[F, Stream[F, Unit]] =
            (Stream.emit(()) ++ Stream.awakeEvery[F](cfg.registryInterval).void)
              .evalMap { _ =>
                registryTick(cfg, paths, bridge, pidLiveness, timing, viewsRef, diagRef, watchersRef, pathsRef)
                  .handleErrorWith(err =>
                    addDiagnostic(diagRef, Diagnostic.Source("engine:registry"), err).as(List.empty)
                  )
              }
              .flatMap(Stream.emits)
          control.parJoinUnbounded
      }
      .drain
  }

  private def registryTick[F[*]: {Fx, Async, TimeSource}](
    cfg: EngineConfig,
    paths: ClaudePaths,
    bridge: StateBridge,
    pidLiveness: Pid => F[Liveness],
    timing: Timing[F],
    viewsRef: Ref[F, Map[SessionId, SessionView]],
    diagRef: Ref[F, Vector[Diagnostic]],
    watchersRef: Ref[F, Map[SessionId, SignallingRef[F, Boolean]]],
    pathsRef: Ref[F, Map[SessionId, KnownPaths]]
  ): F[List[Stream[F, Unit]]] =
    for {
      known    <- pathsRef.get
      registry <- timing.time("registry.total")(RegistryReader.read(paths, pidLiveness, known, timing))
      (metas, ds) = registry
      _        <- ds.traverse_(d => appendDiagnostic(diagRef, d))
      watchers <- watchersRef.get
      decision = RegistryDiff.diff(watchers.keySet, metas)
      now     <- TimeSource[F].currentTime()
      _       <- decision.toStop.toList.traverse_ { id =>
                   watchers.get(id).traverse_(_.set(true)) *>
                     viewsRef.update { m =>
                       m.get(id).fold(m) { view =>
                         m.updated(
                           id,
                           view.copy(activity = ActivityStatus.Ended, endedAt = view.endedAt.orElse(now.some))
                         )
                       }
                     }
                 }
      _       <- watchersRef.update(_ -- decision.toStop)
      _       <- viewsRef.update(_.filter { case (_, view) => keepView(view, now) })
      viewIds <- viewsRef.get.map(_.keySet)
      resolved = metas.map(meta => meta.sessionId -> KnownPaths(meta.slug, meta.transcriptPath, meta.sessionDir)).toMap
      _       <- pathsRef.set(PathsCache.update(known, resolved, viewIds))
      spawned <-
        decision.toSpawn.traverse(meta => spawnWatcher(cfg, bridge, pidLiveness, viewsRef, diagRef, watchersRef, meta))
      _       <- publish(bridge, viewsRef, diagRef)
    } yield spawned

  private def keepView(view: SessionView, now: Instant): Boolean =
    view.endedAt.forall(endedAt => java.time.Duration.between(endedAt, now).getSeconds < EndedPruneSeconds)

  private def spawnWatcher[F[*]: {Fx, Async, TimeSource}](
    cfg: EngineConfig,
    bridge: StateBridge,
    pidLiveness: Pid => F[Liveness],
    viewsRef: Ref[F, Map[SessionId, SessionView]],
    diagRef: Ref[F, Vector[Diagnostic]],
    watchersRef: Ref[F, Map[SessionId, SignallingRef[F, Boolean]]],
    meta: LiveSessionMeta
  ): F[Stream[F, Unit]] =
    SignallingRef[F, Boolean](false).flatMap { halt =>
      watchersRef.update(_.updated(meta.sessionId, halt)).as {
        SessionWatcher
          .stream(cfg, meta, pidLiveness)
          .evalMap { update =>
            viewsRef.update(_.updated(update.sessionId, update.view)) *> publish(bridge, viewsRef, diagRef)
          }
          .interruptWhen(halt)
          .handleErrorWith { err =>
            Stream.eval(addDiagnostic(diagRef, Diagnostic.Source(s"watcher:${meta.sessionId.value}"), err))
          }
      }
    }

  private def publish[F[_]: {Fx, Async, TimeSource}](
    bridge: StateBridge,
    viewsRef: Ref[F, Map[SessionId, SessionView]],
    diagRef: Ref[F, Vector[Diagnostic]]
  ): F[Unit] =
    for {
      views       <- viewsRef.get
      diagnostics <- diagRef.get
      now         <- TimeSource[F].currentTime()
      sessions = views.values.toList.sortBy(_.meta.startedAt.toEpochMilli)
      snapshot = DashboardSnapshot(
                   sessions = sessions,
                   generatedAt = now,
                   totalParseErrors = sessions.map(_.stats.parseErrors).sum,
                   diagnostics = diagnostics
                 )
      _ <- effectOf[F](bridge.publish(snapshot))
    } yield ()

  private def appendDiagnostic[F[_]](diagRef: Ref[F, Vector[Diagnostic]], diagnostic: Diagnostic): F[Unit] =
    diagRef.update(ds => (ds :+ diagnostic).takeRight(DiagnosticsLimit))

  private def addDiagnostic[F[_]: {Async, TimeSource}](
    diagRef: Ref[F, Vector[Diagnostic]],
    source: Diagnostic.Source,
    err: Throwable
  ): F[Unit] =
    TimeSource[F].currentTime().flatMap { now =>
      appendDiagnostic(
        diagRef,
        Diagnostic(now, source, Diagnostic.Message(Option(err.getMessage).getOrElse(err.getClass.getName)))
      )
    }
}
