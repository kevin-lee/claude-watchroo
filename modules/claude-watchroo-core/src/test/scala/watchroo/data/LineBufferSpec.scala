package watchroo.data

import fs2.Chunk
import hedgehog.*
import hedgehog.runner.*

import java.nio.charset.StandardCharsets

object LineBufferSpec extends Properties {

  override def tests: List[Test] = List(
    property("arbitrary byte chunking reassembles the exact lines and carry", propChunking),
    example("empty input yields no lines and empty carry", exampleEmpty)
  )

  private def lineGen: Gen[String] =
    Gen.string(Gen.choice1(Gen.alphaNum, Gen.element1('한', '글', '·', ' ')), Range.linear(0, 30))

  def propChunking: Property =
    for {
      lines    <- Gen.list(lineGen, Range.linear(0, 8)).forAll
      partial  <- lineGen.forAll
      cutSeeds <- Gen.list(Gen.int(Range.linear(0, 10000)), Range.linear(0, 6)).forAll
    } yield {
      val bytes  = (lines.map(_ + "\n").mkString + partial).getBytes(StandardCharsets.UTF_8)
      val cuts   = cutSeeds.map(seed => if (bytes.length == 0) 0 else seed % (bytes.length + 1)).sorted.distinct
      val bounds = (0 :: cuts) ::: List(bytes.length)
      val chunks = bounds.zip(bounds.tail).map { case (from, until) => Chunk.array(bytes, from, until - from) }

      val (collected, carry) =
        chunks.foldLeft((List.empty[String], Chunk.empty[Byte])) {
          case ((acc, c), chunk) =>
            val (ls, c2) = LineBuffer.feed(c, chunk)
            (acc ::: ls, c2)
        }

      Result.all(
        List(
          collected ==== lines,
          new String(carry.toArray, StandardCharsets.UTF_8) ==== partial
        )
      )
    }

  def exampleEmpty: Result = {
    val (lines, carry) = LineBuffer.feed(Chunk.empty, Chunk.empty)
    Result.all(List(lines ==== Nil, carry.isEmpty ==== true))
  }
}
