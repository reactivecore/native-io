import sbtcrossproject.CrossPlugin.autoImport.{CrossType, crossProject}

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "net.reactivecore"

ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-Wunused:all", "-Werror")

lazy val root = rootProject
  .aggregate(core.jvm, core.native)
  .settings(
    name           := "rc-native-io-root",
    publish / skip := true
  )

lazy val core = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Full)
  .in(file("core"))
  .settings(
    name := "rc-native-io",
    libraryDependencies += "org.scalameta" %% "munit" % "1.3.6" % Test
  )
  .jvmSettings(
    Test / fork := true
  )
