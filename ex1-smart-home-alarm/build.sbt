ThisBuild / version := "0.1.0-SNAPSHOT"
ThisBuild / scalaVersion := "3.7.4"

val pekkoVersion = "1.4.0"
val logbackVersion = "1.5.32"
val scalaTestVersion = "3.2.20"

lazy val root = (project in file("."))
  .settings(
    name := "ex1-smart-home-alarm",
    libraryDependencies ++= Seq(
      "org.apache.pekko" %% "pekko-actor-typed" % pekkoVersion,
      "ch.qos.logback" % "logback-classic" % logbackVersion,
      "org.apache.pekko" %% "pekko-actor-testkit-typed" % pekkoVersion % Test,
      "org.scalatest" %% "scalatest" % scalaTestVersion % Test
    )
  )