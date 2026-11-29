ThisBuild / scalaVersion := "2.13.16"
ThisBuild / organization := "org.scholarshipmap"
ThisBuild / version := "0.2.0"

lazy val writeRuntimeClasspath = taskKey[File]("Write the complete runtime classpath for direct Java launches")
lazy val stageRuntime = taskKey[File]("Stage jars for the portable Linux/container launcher")

lazy val root = (project in file(".")).settings(
  name := "scholarship-map",
  Compile / scalaSource := baseDirectory.value / "scala" / "src" / "main" / "scala",
  Compile / resourceDirectory := baseDirectory.value / "scala" / "src" / "main" / "resources",
  Test / scalaSource := baseDirectory.value / "scala" / "src" / "test" / "scala",
  Test / resourceDirectory := baseDirectory.value / "scala" / "src" / "test" / "resources",
  Compile / mainClass := Some("scholarshipmap.Main"),
  libraryDependencies ++= Seq(
    "com.lihaoyi" %% "ujson" % "4.4.3",
    "org.jsoup" % "jsoup" % "1.24.1",
    "org.mongodb" % "mongodb-driver-sync" % "5.1.4",
    "org.apache.kafka" % "kafka-clients" % "3.9.1",
    "org.apache.spark" %% "spark-sql" % "4.0.3",
    "org.apache.spark" %% "spark-sql-kafka-0-10" % "4.0.3",
    "org.apache.spark" %% "spark-mllib" % "4.0.3",
    "org.mongodb.spark" %% "mongo-spark-connector" % "11.1.0",
    "org.scalameta" %% "munit" % "1.3.6" % Test
  ),
  Test / fork := true,
  Compile / run / fork := true,
  Compile / run / javaOptions ++= IO.readLines(baseDirectory.value / "infra" / "jvm.options") ++ Seq("-Xmx2g", "-Dfile.encoding=UTF-8", "-Duser.timezone=UTC"),
  Test / parallelExecution := false,
  Test / javaOptions ++= Seq("-Xmx2g", "-Dfile.encoding=UTF-8", "-Duser.timezone=UTC"),
  Test / javaOptions ++= IO.readLines(baseDirectory.value / "infra" / "jvm.options"),
  scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-encoding", "UTF-8"),
  writeRuntimeClasspath := {
    val files = (Runtime / fullClasspath).value.files
    val out = target.value / "runtime-classpath.txt"
    IO.write(out, files.mkString(java.io.File.pathSeparator))
    out
  },
  stageRuntime := {
    val files = (Runtime / fullClasspath).value.files
    val appJar = (Compile / packageBin).value
    val out = target.value / "stage"
    IO.createDirectory(out / "lib")
    (files.filter(_.isFile) :+ appJar).distinct.foreach(f => IO.copyFile(f, out / "lib" / f.getName))
    out
  }
)
