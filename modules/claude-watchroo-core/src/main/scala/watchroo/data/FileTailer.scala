package watchroo.data

import cats.effect.kernel.Async
import cats.syntax.all.*
import fs2.Chunk
import fs2.io.file.{Files, Path}

import java.nio.charset.StandardCharsets
import scala.annotation.tailrec

object LineBuffer {

  /** Splits accumulated bytes on '\n' (0x0A); complete lines are UTF-8 decoded, the trailing partial line is returned
    * as the new carry.
    */
  def feed(carry: Chunk[Byte], bytes: Chunk[Byte]): (List[String], Chunk[Byte]) = {
    val arr = (carry ++ bytes).toArray

    @tailrec
    def go(from: Int, acc: List[String]): (List[String], Int) =
      arr.indexOf('\n'.toByte, from) match {
        case -1 => (acc.reverse, from)
        case nl => go(nl + 1, new String(arr, from, nl - from, StandardCharsets.UTF_8) :: acc)
      }

    val (lines, rest) = go(0, Nil)
    (lines, Chunk.array(arr, rest, arr.length - rest))
  }
}

final case class TailState(offset: Long, carry: Chunk[Byte])
object TailState {
  val initial: TailState = TailState(0L, Chunk.empty)
}

enum TailEvent {
  case Lines(lines: List[String])
  case Truncated
  case Missing
}

object FileTailer {
  private val ChunkSize = 65536

  def step[F[_]: Async](path: Path, st: TailState): F[(TailState, TailEvent)] = {
    val files = Files.forAsync[F]
    files.exists(path).flatMap {
      case false => (TailState.initial, TailEvent.Missing).pure[F]
      case true =>
        files.size(path).flatMap { size =>
          if (size < st.offset) (TailState.initial, TailEvent.Truncated).pure[F]
          else if (size === st.offset) (st, TailEvent.Lines(Nil)).pure[F]
          else
            files.readRange(path, ChunkSize, st.offset, size).compile.to(Chunk).map { bytes =>
              val (lines, carry) = LineBuffer.feed(st.carry, bytes)
              (TailState(size, carry), TailEvent.Lines(lines))
            }
        }
    }
  }
}
