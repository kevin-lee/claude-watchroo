package watchroo.data

import cats.effect.IO
import extras.hedgehog.ce3.syntax.runner.*
import fs2.io.file.Path
import hedgehog.*
import hedgehog.runner.*

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files as JFiles, Path as JPath, StandardOpenOption}

/** Effectful tailer scenarios on real temp files (never touches ~/.claude). */
object FileTailerSpec extends Properties {

  override def tests: List[Test] = List(
    example("initial read, partial line carry, then append completes it", exampleAppendFlow),
    example("shrunken file is reported as Truncated and re-read from zero", exampleTruncation),
    example("missing file is reported as Missing", exampleMissing)
  )

  private def withTempDir[A](use: JPath => IO[A]): IO[A] =
    IO.blocking(JFiles.createTempDirectory("watchroo-tailer-")).flatMap { dir =>
      use(dir).guarantee(
        IO.blocking {
          JFiles.list(dir).forEach { p =>
            val _ = JFiles.deleteIfExists(p)
            ()
          }
          val _ = JFiles.deleteIfExists(dir)
        }.voidError
      )
    }

  private def write(path: JPath, content: String): IO[Unit] =
    IO.blocking(JFiles.write(path, content.getBytes(UTF_8))).void

  private def append(path: JPath, content: String): IO[Unit] =
    IO.blocking(JFiles.write(path, content.getBytes(UTF_8), StandardOpenOption.APPEND)).void

  def exampleAppendFlow: Result = runIO {
    withTempDir { dir =>
      val jfile = dir.resolve("t.jsonl")
      val path  = Path.fromNioPath(jfile)
      for {
        _     <- write(jfile, "line1\nli")
        first <- FileTailer.step[IO](path, TailState.initial)
        (st1, e1) = first
        _      <- append(jfile, "ne2\nline3\n")
        second <- FileTailer.step[IO](path, st1)
        (st2, e2) = second
        third <- FileTailer.step[IO](path, st2)
        (_, e3) = third
      } yield Result.all(
        List(
          e1 ==== TailEvent.Lines(List("line1")),
          e2 ==== TailEvent.Lines(List("line2", "line3")),
          e3 ==== TailEvent.Lines(Nil)
        )
      )
    }
  }

  def exampleTruncation: Result = runIO {
    withTempDir { dir =>
      val jfile = dir.resolve("t.jsonl")
      val path  = Path.fromNioPath(jfile)
      for {
        _     <- write(jfile, "aaaa\nbbbb\ncccc\n")
        first <- FileTailer.step[IO](path, TailState.initial)
        (st1, e1) = first
        _      <- write(jfile, "x\n")
        second <- FileTailer.step[IO](path, st1)
        (st2, e2) = second
        third <- FileTailer.step[IO](path, st2)
        (_, e3) = third
      } yield Result.all(
        List(
          e1 ==== TailEvent.Lines(List("aaaa", "bbbb", "cccc")),
          e2 ==== TailEvent.Truncated,
          st2 ==== TailState.initial,
          e3 ==== TailEvent.Lines(List("x"))
        )
      )
    }
  }

  def exampleMissing: Result = runIO {
    withTempDir { dir =>
      val path = Path.fromNioPath(dir.resolve("does-not-exist.jsonl"))
      FileTailer.step[IO](path, TailState.initial).map {
        case (st, event) =>
          Result.all(
            List(
              event ==== TailEvent.Missing,
              st ==== TailState.initial
            )
          )
      }
    }
  }
}
