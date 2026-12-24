import sbtcrossproject.CrossPlugin.autoImport.{CrossType, crossProject}

// A GitHub tag starting with v, e.g. v0.3.0, gives the version of the artifacts (0.3.0)
val gitTag: Option[String] = sys.env.get("GITHUB_REF").flatMap { ref =>
  if (ref.startsWith("refs/tags/")) Some(ref.stripPrefix("refs/tags/"))
  else None
}

val versionTag = gitTag
  .filter(_.startsWith("v"))
  .map(_.stripPrefix("v"))

val snapshotVersion = "0.1-SNAPSHOT"
val artefactVersion = versionTag.getOrElse(snapshotVersion)

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "net.reactivecore"
ThisBuild / version      := artefactVersion

ThisBuild / description := "Direct-style networking library for Scala and Scala Native"
ThisBuild / licenses    := List(License.Apache2)
ThisBuild / homepage    := Some(url("https://github.com/reactivecore/native-io"))
ThisBuild / scmInfo     := Some(
  ScmInfo(url("https://github.com/reactivecore/native-io"), "scm:git:git@github.com:reactivecore/native-io.git")
)
ThisBuild / developers  := List(
  Developer(
    id = "nob13",
    name = "Norbert Schultz",
    email = "norbert.schultz@reactivecore.de",
    url = url("https://www.reactivecore.de")
  )
)
ThisBuild / publishTo   := {
  if (isSnapshot.value) Some("central-snapshots" at "https://central.sonatype.com/repository/maven-snapshots/")
  else localStaging.value
}

ThisBuild / scalacOptions ++= Seq(
  "-deprecation",
  "-feature",
  "-Wunused:all",
  "-Werror",
  "-no-indent", // Braces instead of significant indentation
  "-old-syntax" // Parentheses around conditions instead of `then` / `do`
)

// Links one Native program at a time
Global / concurrentRestrictions += Tags.limit(NativeTags.Link, 1)

lazy val root = rootProject
  .aggregate(
    core.jvm,
    core.native,
    http.jvm,
    http.native,
    httpServer.jvm,
    httpServer.native,
    httpWs.jvm,
    httpWs.native,
    httpClient.jvm,
    httpClient.native,
    sttpClient.jvm,
    sttpClient.native,
    tapir.jvm,
    tapir.native,
    loadtest.jvm,
    loadtest.native,
    autobahn.jvm,
    autobahn.native
  )
  .settings(
    name               := "native-io-root",
    publish / skip     := true,
    sonaDeploymentName := s"${organization.value}:native-io:${version.value}"
  )

lazy val core = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("core"))
  .settings(
    name                                   := "native-io",
    libraryDependencies += "org.scalameta" %% "munit" % "1.3.7" % Test
  )
  .jvmSettings(
    Test / fork := true
  )

lazy val http = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("http"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(
    name := "native-io-http",
    libraryDependencies ++= Seq(
      "com.softwaremill.sttp.model" %% "core"  % "1.9.2",
      "org.scalameta"               %% "munit" % "1.3.7" % Test
    )
  )
  .jvmSettings(
    Test / fork := true
  )

lazy val httpServer = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("http-server"))
  .dependsOn(http % "compile->compile;test->test")
  .settings(
    name := "native-io-http-server",
    libraryDependencies ++= Seq(
      "com.softwaremill.ox" %% "core"  % "1.1.3",
      "org.scalameta"       %% "munit" % "1.3.7" % Test
    )
  )
  .jvmSettings(
    Test / fork := true
  )

lazy val httpWs = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("http-ws"))
  .dependsOn(http % "compile->compile;test->test", httpServer % "test->test")
  .settings(
    name := "native-io-http-ws",
    libraryDependencies ++= Seq(
      "com.softwaremill.sttp.shared" %% "ws"    % "1.6.0",
      "org.scalameta"                %% "munit" % "1.3.7" % Test
    )
  )
  .jvmSettings(
    Test / fork := true
  )

lazy val httpClient = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("http-client"))
  .dependsOn(http % "compile->compile;test->test", httpServer % "test->test")
  .settings(
    name                                   := "native-io-http-client",
    libraryDependencies += "org.scalameta" %% "munit" % "1.3.7" % Test
  )
  .jvmSettings(
    Test / fork := true
  )

lazy val sttpClient = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("sttp-client"))
  .dependsOn(httpClient, httpServer % "test->test")
  .settings(
    name := "native-io-sttp-client",
    libraryDependencies ++= Seq(
      "com.softwaremill.sttp.client4" %% "core"  % "4.2.0",
      "org.scalameta"                 %% "munit" % "1.3.7" % Test
    )
  )
  .jvmSettings(
    Test / fork := true
  )

lazy val tapir = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("tapir"))
  .dependsOn(httpServer % "compile->compile;test->test", httpWs)
  .settings(
    name := "native-io-tapir",
    libraryDependencies ++= Seq(
      "com.softwaremill.sttp.tapir" %% "tapir-server"     % "1.14.5",
      "com.softwaremill.sttp.tapir" %% "tapir-json-circe" % "1.14.5" % Test,
      "org.scalameta"               %% "munit"            % "1.3.7"  % Test
    )
  )
  .jvmSettings(
    Test / fork                                          := true,
    Test / envVars                                       := Map("LC_ALL" -> "C.UTF-8"),
    libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-server-tests" % "1.14.5" % Test
  )

// The server that loadtest/run.sh puts under load; not published.
lazy val loadtest = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Pure)
  .in(file("loadtest"))
  .dependsOn(tapir)
  .settings(
    name                                                 := "native-io-loadtest",
    publish / skip                                       := true,
    libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-json-circe" % "1.14.5"
  )
  .jvmSettings(writesClasspath)
  .nativeSettings(
    nativeConfig ~= {
      _.withMode(scala.scalanative.build.Mode.releaseFast)
        .withGarbageCollectorConfig(_.withMaxHeapSize(scala.scalanative.build.MemorySize.gb(1)))
    }
  )

// The peers that autobahn/run.sh tests with the Autobahn test suite; not published.
lazy val autobahn = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Pure)
  .in(file("autobahn"))
  .dependsOn(tapir)
  .settings(
    name           := "native-io-autobahn",
    publish / skip := true
  )
  .jvmSettings(writesClasspath)
  .nativeSettings(
    nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFast))
  )

lazy val classpathFile = taskKey[Unit]("Writes the runtime classpath to tmp/<name>-classpath")

// Writes the runtime classpath of a program for its run script
lazy val writesClasspath = classpathFile := Def.uncached {
  val converter = fileConverter.value
  val jars      = (Runtime / fullClasspathAsJars).value.map(jar => converter.toPath(jar.data))
  val file      = (LocalRootProject / baseDirectory).value / "tmp" / s"${name.value}-classpath"
  IO.write(file, jars.mkString(java.io.File.pathSeparator))
}

addCommandAlias("lint", "scalafmtAll; scalafmtSbt")
addCommandAlias("lintCheck", "scalafmtCheckAll; scalafmtSbtCheck")
