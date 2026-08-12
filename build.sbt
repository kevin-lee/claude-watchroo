import scala.scalanative.build.*

ThisBuild / organization := props.Org
ThisBuild / scalaVersion := props.ScalaVersion
ThisBuild / scalacOptions := List("-deprecation", "-feature", "-unchecked", "-Wunused:all")

lazy val root = (project in file("."))
  .enablePlugins(DevOopsGitHubReleasePlugin)
  .settings(
    name := props.ProjectName,
    /* GitHub Release { */
    devOopsPackagedArtifacts := List(
      "modules/claude-watchroo-tui/target/scala-*/claude-watchroo-tui-*"
    ),
    /* } GitHub Release */
  )
  .settings(noPublish)
  .aggregate(core, tui)

lazy val core = (project in file("modules/claude-watchroo-core"))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name := "claude-watchroo-core",
    publish / skip := true,
    libraryDependencies ++= List(
      libs.cats.value,
      libs.catsEffect.value,
      //
      libs.fs2Core.value,
      libs.fs2Io.value,
      //
      libs.circeCore.value,
      libs.circeParser.value,
      libs.jsoniterScalaCore.value,
      libs.jsoniterScalaMacros.value,
      //
      libs.refined4sCore.value,
      libs.refined4sCats.value,
      libs.refined4sCirce.value,
      //
      libs.effectieCore.value,
      libs.effectieSyntax.value,
      libs.effectieCatsEffect3.value,
      libs.effectieTime.value,
      libs.effectieTimeCatsEffect3.value,
      //
      libs.extrasCats.value,
      //
      libs.scalaJavaTime.value,
      //
      libs.tests.hedgehogCore.value,
      libs.tests.hedgehogRunner.value,
      libs.tests.hedgehogSbt.value,
      libs.tests.extrasHedgehogCe3.value,
    ),
  )

lazy val tui = (project in file("modules/claude-watchroo-tui"))
  .enablePlugins(ScalaNativePlugin)
  .enablePlugins(BuildInfoPlugin)
  .dependsOn(core)
  .settings(
    name := "claude-watchroo-tui",
    publish / skip := true,
    buildInfoKeys := List[BuildInfoKey](name, version, scalaVersion, sbtVersion),
    buildInfoObject := "WatchrooInfo",
    buildInfoPackage := "watchroo.info",
    libraryDependencies ++= List(
      libs.layoutz.value,
      //
      libs.decline.value,
      libs.declineEffect.value,
      //
      libs.extrasRender.value,
      libs.refined4sExtrasRender.value,
      //
      libs.tests.hedgehogCore.value,
      libs.tests.hedgehogRunner.value,
      libs.tests.hedgehogSbt.value,
    ),
    nativeConfig ~= { c =>
      c.withBaseName(props.NativeBaseName)
        .withMode(Mode.releaseFast)
        .withLTO(LTO.none)
        .withGC(GC.immix)
        .withMultithreading(true)
    },
    Compile / mainClass := Some("watchroo.tui.Main"),
  )

lazy val props = new {

  val ScalaVersion = "3.8.4"

  val Org = "io.kevinlee"

  private val GitHubRepo = findRepoOrgAndName

  val GitHubUser = GitHubRepo.fold("kevin-lee")(_.orgToString)
  val RepoName   = GitHubRepo.fold("claude-watchroo")(_.nameToString)

  val ProjectName = RepoName

  val NativeBaseName = "claude-watchroo-tui"

  val CatsVersion = "2.13.0"

  val CatsEffectVersion = "3.7.0"

  val Fs2Version = "3.13.0"

  val CirceVersion = "0.14.16"

  val JsoniterScalaVersion = "2.40.1"

  val Refined4sVersion = "1.20.0"

  val EffectieVersion = "2.5.0"

  val ExtrasVersion = "0.56.0"

  val ScalaJavaTimeVersion = "2.7.0"

  val LayoutzVersion = "0.8.0"

  val DeclineVersion = "2.6.2"

  //

  val HedgehogVersion = "0.13.1"
}

lazy val libs = new {

  lazy val cats = Def.setting("org.typelevel" %%% "cats-core" % props.CatsVersion)

  lazy val catsEffect = Def.setting("org.typelevel" %%% "cats-effect" % props.CatsEffectVersion)

  lazy val fs2Core = Def.setting("co.fs2" %%% "fs2-core" % props.Fs2Version)
  lazy val fs2Io   = Def.setting("co.fs2" %%% "fs2-io" % props.Fs2Version)

  lazy val circeCore   = Def.setting("io.circe" %%% "circe-core" % props.CirceVersion)
  lazy val circeParser = Def.setting("io.circe" %%% "circe-parser" % props.CirceVersion)

  lazy val jsoniterScalaCore = Def.setting(
    "com.github.plokhotnyuk.jsoniter-scala" %%% "jsoniter-scala-core" % props.JsoniterScalaVersion
  )

  lazy val jsoniterScalaMacros = Def.setting(
    "com.github.plokhotnyuk.jsoniter-scala" %%% "jsoniter-scala-macros" % props.JsoniterScalaVersion % "compile-internal"
  )

  lazy val refined4sCore         = Def.setting("io.kevinlee" %%% "refined4s-core" % props.Refined4sVersion)
  lazy val refined4sCats         = Def.setting("io.kevinlee" %%% "refined4s-cats" % props.Refined4sVersion)
  lazy val refined4sCirce        = Def.setting("io.kevinlee" %%% "refined4s-circe" % props.Refined4sVersion)
  lazy val refined4sExtrasRender = Def.setting("io.kevinlee" %%% "refined4s-extras-render" % props.Refined4sVersion)

  lazy val effectieCore            = Def.setting("io.kevinlee" %%% "effectie-core" % props.EffectieVersion)
  lazy val effectieSyntax          = Def.setting("io.kevinlee" %%% "effectie-syntax" % props.EffectieVersion)
  lazy val effectieCatsEffect3     = Def.setting("io.kevinlee" %%% "effectie-cats-effect3" % props.EffectieVersion)
  lazy val effectieTime            = Def.setting("io.kevinlee" %%% "effectie-time" % props.EffectieVersion)
  lazy val effectieTimeCatsEffect3 =
    Def.setting("io.kevinlee" %%% "effectie-time-cats-effect3" % props.EffectieVersion)

  lazy val extrasCats   = Def.setting("io.kevinlee" %%% "extras-cats" % props.ExtrasVersion)
  lazy val extrasRender = Def.setting("io.kevinlee" %%% "extras-render" % props.ExtrasVersion)

  lazy val scalaJavaTime = Def.setting("io.github.cquiroz" %%% "scala-java-time" % props.ScalaJavaTimeVersion)

  lazy val layoutz = Def.setting("xyz.matthieucourt" %%% "layoutz" % props.LayoutzVersion)

  lazy val decline       = Def.setting("com.monovore" %%% "decline" % props.DeclineVersion)
  lazy val declineEffect = Def.setting("com.monovore" %%% "decline-effect" % props.DeclineVersion)

  //

  lazy val tests = new {

    lazy val hedgehogCore      = Def.setting("qa.hedgehog" %%% "hedgehog-core" % props.HedgehogVersion % Test)
    lazy val hedgehogRunner    = Def.setting("qa.hedgehog" %%% "hedgehog-runner" % props.HedgehogVersion % Test)
    lazy val hedgehogSbt       = Def.setting("qa.hedgehog" %%% "hedgehog-sbt" % props.HedgehogVersion % Test)
    lazy val extrasHedgehogCe3 = Def.setting("io.kevinlee" %%% "extras-hedgehog-ce3" % props.ExtrasVersion % Test)

  }
}
