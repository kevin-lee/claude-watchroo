package watchroo.tui

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*
import watchroo.data.ClaudePaths

object MaskingSpec extends Properties {

  override def tests: List[Test] = List(
    property("maskSessionId preserves length", propMaskLength),
    property("maskSessionId keeps the first 8 characters", propMaskPrefix),
    property("maskSessionId masks everything after index 7 except hyphens", propMaskTail),
    property("maskSessionId returns strings of length at most 8 unchanged", propMaskShort),
    example("maskSessionId masks a canonical UUID", exampleMaskUuid),
    example("MaskMode.next cycles show-all to id to privacy and back", exampleMaskModeCycle),
    property("redactHome removes the home path and its slug form", propRedactHome),
    example("redactHome with no home returns the text unchanged", exampleRedactNoHome),
    property("privacyPath keeps only the first and last segments for deep paths", propPrivacyPathDeep),
    property("privacyPath returns paths with at most two segments unchanged", propPrivacyPathShallow)
  )

  private val genIdLike: Gen[String] =
    Gen.string(Gen.frequency1(9 -> Gen.alphaNum, 1 -> Gen.constant('-')), Range.linear(0, 40))

  def propMaskLength: Property =
    for {
      value <- genIdLike.forAll
    } yield format.maskSessionId(value).length ==== value.length

  def propMaskPrefix: Property =
    for {
      value <- genIdLike.forAll
    } yield format.maskSessionId(value).take(8) ==== value.take(8)

  def propMaskTail: Property =
    for {
      value <- genIdLike.forAll
    } yield {
      val expected = value.drop(8).map(c => if (c === '-') c else '*')
      format.maskSessionId(value).drop(8) ==== expected
    }

  def propMaskShort: Property =
    for {
      value <- Gen.string(Gen.alphaNum, Range.linear(0, 8)).forAll
    } yield format.maskSessionId(value) ==== value

  def exampleMaskUuid: Result =
    format.maskSessionId("47216f6c-9ec2-455c-adcb-0d6632505ada") ====
      "47216f6c-****-****-****-************"

  def exampleMaskModeCycle: Result =
    Result.all(
      List(
        MaskMode.ShowAll.next ==== MaskMode.MaskSessionId,
        MaskMode.MaskSessionId.next ==== MaskMode.Privacy,
        MaskMode.Privacy.next ==== MaskMode.ShowAll,
        MaskMode.ShowAll.next.next.next ==== MaskMode.ShowAll
      )
    )

  def propRedactHome: Property =
    for {
      name   <- Gen.string(Gen.alphaNum, Range.linear(1, 12)).forAll
      before <- Gen.string(Gen.alphaNum, Range.linear(0, 10)).forAll
      after  <- Gen.string(Gen.alphaNum, Range.linear(0, 10)).forAll
    } yield {
      val home     = s"/Users/$name"
      val slug     = ClaudePaths.slugify(home).value
      val text     = s"$before $home/project $slug-project $after"
      val redacted = format.redactHome(text, home.some)
      Result.all(
        List(
          Result.diffNamed("raw home is gone", redacted, home)((r, h) => !r.contains(h)),
          Result.diffNamed("slug form is gone", redacted, slug)((r, s) => !r.contains(s))
        )
      )
    }

  def exampleRedactNoHome: Result =
    format.redactHome("/Users/kevinlee/project", none[String]) ==== "/Users/kevinlee/project"

  def propPrivacyPathDeep: Property =
    for {
      segments <- Gen.list(Gen.string(Gen.alphaNum, Range.linear(1, 8)), Range.linear(2, 7)).forAll
    } yield {
      val path = ("~" :: segments).mkString("/")
      format.privacyPath(path) ==== s"~/…/${segments.last}"
    }

  def propPrivacyPathShallow: Property =
    for {
      first  <- Gen.string(Gen.alphaNum, Range.linear(1, 8)).forAll
      second <- Gen.string(Gen.alphaNum, Range.linear(1, 8)).forAll
    } yield Result.all(
      List(
        format.privacyPath(first) ==== first,
        format.privacyPath(s"$first/$second") ==== s"$first/$second"
      )
    )
}
