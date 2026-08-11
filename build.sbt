import scala.scalanative.build.*

ThisBuild / organization  := "io.kevinlee"
ThisBuild / scalaVersion  := "3.8.4"
ThisBuild / scalacOptions := List("-deprecation", "-feature", "-unchecked", "-Wunused:all")

lazy val root = (project in file("."))
  .enablePlugins(DevOopsGitHubReleasePlugin)
  .settings(
    name           := "claude-watchroo",
    publish / skip := true,
    /* GitHub Release { */
    devOopsPackagedArtifacts := List(
      "modules/claude-watchroo-tui/target/scala-*/claude-watchroo-tui-*"
    ),
    /* } GitHub Release */
  )
  .aggregate(core, tui)

lazy val core = (project in file("modules/claude-watchroo-core"))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name           := "claude-watchroo-core",
    publish / skip := true,
    libraryDependencies ++= List(
      "org.typelevel"                         %%% "cats-core"            % "2.13.0",
      "org.typelevel"                         %%% "cats-effect"          % "3.7.0",
      "co.fs2"                                %%% "fs2-core"             % "3.13.0",
      "co.fs2"                                %%% "fs2-io"               % "3.13.0",
      "io.circe"                              %%% "circe-core"           % "0.14.16",
      "io.circe"                              %%% "circe-parser"         % "0.14.16",
      "com.github.plokhotnyuk.jsoniter-scala" %%% "jsoniter-scala-core"  % "2.40.1",
      "com.github.plokhotnyuk.jsoniter-scala" %%% "jsoniter-scala-macros" % "2.40.1" % "compile-internal",
      "io.kevinlee"                           %%% "refined4s-core"       % "1.20.0",
      "io.kevinlee"                           %%% "refined4s-cats"       % "1.20.0",
      "io.kevinlee"                           %%% "refined4s-circe"      % "1.20.0",
      "io.kevinlee"                           %%% "effectie-core"        % "2.5.0",
      "io.kevinlee"                           %%% "effectie-syntax"      % "2.5.0",
      "io.kevinlee"                           %%% "effectie-cats-effect3" % "2.5.0",
      "io.kevinlee"                           %%% "effectie-time"        % "2.5.0",
      "io.kevinlee"                           %%% "effectie-time-cats-effect3" % "2.5.0",
      "io.kevinlee"                           %%% "extras-cats"          % "0.56.0",
      "io.github.cquiroz"                     %%% "scala-java-time"      % "2.7.0",
      "qa.hedgehog"                           %%% "hedgehog-core"        % "0.13.1" % Test,
      "qa.hedgehog"                           %%% "hedgehog-runner"      % "0.13.1" % Test,
      "qa.hedgehog"                           %%% "hedgehog-sbt"         % "0.13.1" % Test,
      "io.kevinlee"                           %%% "extras-hedgehog-ce3"  % "0.56.0" % Test,
    ),
    testFrameworks += TestFramework("hedgehog.sbt.Framework"),
  )

lazy val tui = (project in file("modules/claude-watchroo-tui"))
  .enablePlugins(ScalaNativePlugin)
  .enablePlugins(BuildInfoPlugin)
  .dependsOn(core)
  .settings(
    name           := "claude-watchroo-tui",
    publish / skip := true,
    buildInfoKeys    := List[BuildInfoKey](name, version, scalaVersion, sbtVersion),
    buildInfoObject  := "WatchrooInfo",
    buildInfoPackage := "watchroo.info",
    libraryDependencies ++= List(
      "xyz.matthieucourt" %%% "layoutz"                % "0.8.0",
      "com.monovore"      %%% "decline"                % "2.6.2",
      "com.monovore"      %%% "decline-effect"         % "2.6.2",
      "io.kevinlee"       %%% "extras-render"          % "0.56.0",
      "io.kevinlee"       %%% "refined4s-extras-render" % "1.20.0",
      "qa.hedgehog"       %%% "hedgehog-core"          % "0.13.1" % Test,
      "qa.hedgehog"       %%% "hedgehog-runner"        % "0.13.1" % Test,
      "qa.hedgehog"       %%% "hedgehog-sbt"           % "0.13.1" % Test,
    ),
    testFrameworks += TestFramework("hedgehog.sbt.Framework"),
    nativeConfig ~= { c =>
      c.withBaseName("claude-watchroo-tui")
        .withMode(Mode.releaseFast)
        .withLTO(LTO.none)
        .withGC(GC.immix)
        .withMultithreading(true)
    },
    Compile / mainClass := Some("watchroo.tui.Main"),
  )
