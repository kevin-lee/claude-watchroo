package watchroo.data

import cats.effect.IO
import effectie.instances.ce3.fx.given
import effectie.time.TimeSource
import extras.hedgehog.ce3.syntax.runner.*
import fs2.io.file.Path
import hedgehog.*
import hedgehog.runner.*
import watchroo.domain.*

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files as JFiles, Path as JPath}
import java.time.Instant

/** Effectful scanner scenarios on real temp files (never touches ~/.claude). */
object SubagentScannerSpec extends Properties {

  private val fixedNow: Instant = Instant.ofEpochMilli(1786406400000L)

  private given fixedTimeSource: TimeSource[IO] =
    TimeSource.withSources[IO]("SubagentScannerSpec", IO.pure(fixedNow), IO.pure(0L))

  override def tests: List[Test] = List(
    example("scanning with known ids returns exactly the newly-seen agents", exampleSkipsKnown),
    example("scanning with no known ids returns every agent", exampleFullScan),
    example("a missing subagents directory yields no agents", exampleMissingDir),
    example("a malformed meta file yields a diagnostic stamped by the injected TimeSource", exampleMalformedMeta)
  )

  private def withTempDir[A](use: JPath => IO[A]): IO[A] =
    IO.blocking(JFiles.createTempDirectory("watchroo-scanner-")).flatMap { dir =>
      use(dir).guarantee(
        IO.blocking {
          val sub = dir.resolve("subagents")
          if (JFiles.exists(sub)) {
            JFiles.list(sub).forEach { p =>
              val _ = JFiles.deleteIfExists(p)
              ()
            }
            val _ = JFiles.deleteIfExists(sub)
            ()
          } else ()
          val _   = JFiles.deleteIfExists(dir)
          ()
        }.voidError
      )
    }

  private def write(path: JPath, content: String): IO[Unit] =
    IO.blocking(JFiles.write(path, content.getBytes(UTF_8))).void

  private def metaJson(description: String): String =
    s"""{"agentType":"general-purpose","description":"$description","toolUseId":"toolu_1","spawnDepth":1}"""

  def exampleSkipsKnown: Result = runIO {
    withTempDir { dir =>
      val sub = dir.resolve("subagents")
      for {
        _       <- IO.blocking(JFiles.createDirectory(sub)).void
        _       <- write(sub.resolve("agent-aaa.meta.json"), metaJson("known"))
        _       <- write(sub.resolve("agent-bbb.meta.json"), metaJson("fresh"))
        scanned <- SubagentScanner.scan[IO](Path.fromNioPath(dir), Set(AgentId("aaa")))
        (metas, diagnostics) = scanned
      } yield Result.all(
        List(
          metas.map { case (id, _) => id } ==== List(AgentId("bbb")),
          metas.map { case (_, meta) => meta.description } ==== List(Some("fresh")),
          diagnostics ==== Nil
        )
      )
    }
  }

  def exampleFullScan: Result = runIO {
    withTempDir { dir =>
      val sub = dir.resolve("subagents")
      for {
        _       <- IO.blocking(JFiles.createDirectory(sub)).void
        _       <- write(sub.resolve("agent-aaa.meta.json"), metaJson("first"))
        _       <- write(sub.resolve("agent-bbb.meta.json"), metaJson("second"))
        scanned <- SubagentScanner.scan[IO](Path.fromNioPath(dir), Set.empty)
        (metas, diagnostics) = scanned
      } yield Result.all(
        List(
          metas.map { case (id, _) => id }.sortBy(_.value) ==== List(AgentId("aaa"), AgentId("bbb")),
          diagnostics ==== Nil
        )
      )
    }
  }

  def exampleMalformedMeta: Result = runIO {
    withTempDir { dir =>
      val sub = dir.resolve("subagents")
      for {
        _       <- IO.blocking(JFiles.createDirectory(sub)).void
        _       <- write(sub.resolve("agent-ccc.meta.json"), "{ not json")
        scanned <- SubagentScanner.scan[IO](Path.fromNioPath(dir), Set.empty)
        (metas, diagnostics) = scanned
      } yield Result.all(
        List(
          metas ==== Nil,
          diagnostics.map(_.at) ==== List(fixedNow),
          diagnostics.map(_.source) ==== List(Diagnostic.Source("subagent-meta:agent-ccc.meta.json"))
        )
      )
    }
  }

  def exampleMissingDir: Result = runIO {
    withTempDir { dir =>
      SubagentScanner.scan[IO](Path.fromNioPath(dir), Set.empty).map {
        case (metas, diagnostics) =>
          Result.all(
            List(
              metas ==== Nil,
              diagnostics ==== Nil
            )
          )
      }
    }
  }
}
