addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.12")
addSbtPlugin("org.scalameta"    % "sbt-scalafmt"     % "2.6.2")

addSbtPlugin("org.typelevel" % "sbt-tpolecat" % "0.5.7")

addSbtPlugin("com.eed3si9n" % "sbt-buildinfo" % "0.13.1")

val SbtDevOopsVersion   = "3.7.0"
addSbtPlugin("io.kevinlee" % "sbt-devoops-scala"   % SbtDevOopsVersion)
addSbtPlugin("io.kevinlee" % "sbt-devoops-github"  % SbtDevOopsVersion)
addSbtPlugin("io.kevinlee" % "sbt-devoops-starter" % SbtDevOopsVersion)
