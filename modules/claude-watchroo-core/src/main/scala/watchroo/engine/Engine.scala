package watchroo.engine

import cats.effect.kernel.{Async, Clock, Ref, Resource, Sync}
import cats.effect.syntax.spawn.*
import cats.syntax.all.*
import effectie.core.Fx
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
  contextWindowOverrides: Map[String, Long]
)

/** Pure registry-diff decisions, extracted for property testing. */
object RegistryDiff {
  final case class Decision(toSpawn: List[LiveSessionMeta], toStop: Set[SessionId])

  def diff(current: Set[SessionId], registry: List[LiveSessionMeta]): Decision = {
    val alive    = registry.filter(_.alive)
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

  def resource[F[_]: Fx: Async](cfg: EngineConfig, paths: ClaudePaths): Resource[F, StateBridge] =
    Resource.eval(Clock[F].realTimeInstant).flatMap { now =>
      val bridge = StateBridge.create(DashboardSnapshot.empty(now))
      stream(cfg, paths, bridge).compile.drain.background.as(bridge)
    }

  def stream[F[_]: Fx: Async](cfg: EngineConfig, paths: ClaudePaths, bridge: StateBridge): Stream[F, Nothing] = {
    val isAlive: Pid => F[Boolean] = pid => Sync[F].delay(PlatformOps.isPidAlive(pid))
    Stream
      .eval(
        (
          Ref.of[F, Map[SessionId, SessionView]](Map.empty),
          Ref.of[F, Vector[Diagnostic]](Vector.empty),
          Ref.of[F, Map[SessionId, SignallingRef[F, Boolean]]](Map.empty)
        ).tupled
      )
      .flatMap {
        case (viewsRef, diagRef, watchersRef) =>
          val control: Stream[F, Stream[F, Unit]] =
            (Stream.emit(()) ++ Stream.awakeEvery[F](cfg.registryInterval).void)
              .evalMap { _ =>
                registryTick(cfg, paths, bridge, isAlive, viewsRef, diagRef, watchersRef)
                  .handleErrorWith(err => addDiagnostic(diagRef, "engine:registry", err).as(List.empty))
              }
              .flatMap(Stream.emits)
          control.parJoinUnbounded
      }
      .drain
  }

  private def registryTick[F[_]: Fx: Async](
    cfg: EngineConfig,
    paths: ClaudePaths,
    bridge: StateBridge,
    isAlive: Pid => F[Boolean],
    viewsRef: Ref[F, Map[SessionId, SessionView]],
    diagRef: Ref[F, Vector[Diagnostic]],
    watchersRef: Ref[F, Map[SessionId, SignallingRef[F, Boolean]]]
  ): F[List[Stream[F, Unit]]] =
    for {
      views <- viewsRef.get
      known       = views.map {
                      case (id, view) =>
                        id -> KnownPaths(view.meta.slug, view.meta.transcriptPath, view.meta.sessionDir)
                    }
      registry <- RegistryReader.read(paths, isAlive, known)
      (metas, ds) = registry
      _        <- ds.traverse_(d => appendDiagnostic(diagRef, d))
      watchers <- watchersRef.get
      decision = RegistryDiff.diff(watchers.keySet, metas)
      now     <- Clock[F].realTimeInstant
      _       <- decision.toStop.toList.traverse_ { id =>
                   watchers.get(id).traverse_(_.set(true)) *>
                     viewsRef.update { m =>
                       m.get(id).fold(m) { view =>
                         m.updated(
                           id,
                           view.copy(activity = ActivityStatus.Ended, endedAt = view.endedAt.orElse(Some(now)))
                         )
                       }
                     }
                 }
      _       <- watchersRef.update(_ -- decision.toStop)
      _       <- viewsRef.update(_.filter { case (_, view) => keepView(view, now) })
      spawned <-
        decision.toSpawn.traverse(meta => spawnWatcher(cfg, bridge, isAlive, viewsRef, diagRef, watchersRef, meta))
      _       <- publish(bridge, viewsRef, diagRef)
    } yield spawned

  private def keepView(view: SessionView, now: Instant): Boolean =
    view.endedAt.forall(endedAt => java.time.Duration.between(endedAt, now).getSeconds < EndedPruneSeconds)

  private def spawnWatcher[F[_]: Fx: Async](
    cfg: EngineConfig,
    bridge: StateBridge,
    isAlive: Pid => F[Boolean],
    viewsRef: Ref[F, Map[SessionId, SessionView]],
    diagRef: Ref[F, Vector[Diagnostic]],
    watchersRef: Ref[F, Map[SessionId, SignallingRef[F, Boolean]]],
    meta: LiveSessionMeta
  ): F[Stream[F, Unit]] =
    SignallingRef[F, Boolean](false).flatMap { halt =>
      watchersRef.update(_.updated(meta.sessionId, halt)).as {
        SessionWatcher
          .stream(cfg, meta, isAlive)
          .evalMap { update =>
            viewsRef.update(_.updated(update.sessionId, update.view)) *> publish(bridge, viewsRef, diagRef)
          }
          .interruptWhen(halt)
          .handleErrorWith { err =>
            Stream.eval(addDiagnostic(diagRef, s"watcher:${meta.sessionId.value}", err))
          }
      }
    }

  private def publish[F[_]: Async](
    bridge: StateBridge,
    viewsRef: Ref[F, Map[SessionId, SessionView]],
    diagRef: Ref[F, Vector[Diagnostic]]
  ): F[Unit] =
    for {
      views       <- viewsRef.get
      diagnostics <- diagRef.get
      now         <- Clock[F].realTimeInstant
      sessions = views.values.toList.sortBy(_.meta.startedAt.toEpochMilli)
      snapshot = DashboardSnapshot(
                   sessions = sessions,
                   generatedAt = now,
                   totalParseErrors = sessions.map(_.stats.parseErrors).sum,
                   diagnostics = diagnostics
                 )
      _ <- Sync[F].delay(bridge.publish(snapshot))
    } yield ()

  private def appendDiagnostic[F[_]](diagRef: Ref[F, Vector[Diagnostic]], diagnostic: Diagnostic): F[Unit] =
    diagRef.update(ds => (ds :+ diagnostic).takeRight(DiagnosticsLimit))

  private def addDiagnostic[F[_]: Async](
    diagRef: Ref[F, Vector[Diagnostic]],
    source: String,
    err: Throwable
  ): F[Unit] =
    Clock[F].realTimeInstant.flatMap { now =>
      appendDiagnostic(diagRef, Diagnostic(now, source, Option(err.getMessage).getOrElse(err.getClass.getName)))
    }
}
