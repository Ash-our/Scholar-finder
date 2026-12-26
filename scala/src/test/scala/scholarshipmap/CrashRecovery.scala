package scholarshipmap

import java.nio.file.{Files, Path}
import java.time.Instant
import java.util.UUID
import java.util.concurrent.{CountDownLatch, TimeUnit}
import org.apache.spark.sql.streaming.StreamingQueryProgress
import org.bson.Document
import scala.util.Using
import ujson.{Arr, Obj, Value}

/** Standalone integration check. Only a dedicated child driver can be killed. */
object CrashRecovery {
  private val catalogue = "scholarship_catalogue"
  private val windows = "source_observation_windows"
  private val paused = new CountDownLatch(1)

  private def settings(token: String): Settings = {
    require(token.matches("[a-f0-9]{12}"))
    val base = Settings.load()
    base.copy(mongoDatabase = s"scholarshipmap_crash_${token}_demo",
      kafkaTopic = s"scholarships.crash.$token.demo", sparkMaster = "local[2]",
      checkpointDir = base.root.resolve(s".runtime/scenarios/crash-$token").toString)
  }

  private def fixture(id: String, seconds: Int): Obj = Events.make(
    Obj("id" -> id, "source_id" -> "finder", "source_record_id" -> id,
      "title" -> s"Recovery fixture $id", "source_url" -> s"https://example.org/$id"),
    Instant.parse("2026-12-01T12:00:30Z").plusSeconds(seconds), mode = "replay")

  private val events = Seq(fixture("seed", 0), fixture("interrupted", 1), fixture("backlog", 2))

  // The first audit lookup happens before the writes. Block the second one,
  // once Mongo has acknowledged the interrupted row, without changing the sink.
  private class PausingRepository(config: Settings) extends MongoRepository(config) {
    override protected def collection(name: String) = {
      if (name == "ingest_events" && db.getCollection("scholarships")
          .countDocuments(new Document("_id", "interrupted")) == 1) {
        paused.countDown()
        Thread.sleep(180000)
        throw new IllegalStateException("Supervisor did not terminate the child")
      }
      super.collection(name)
    }
  }

  private def evidence(p: StreamingQueryProgress): Obj = {
    val source = p.sources.head
    Obj("query" -> p.name, "id" -> p.id.toString, "run" -> p.runId.toString,
      "batch" -> p.batchId.toInt, "rows" -> p.numInputRows.toInt,
      "start" -> Option(source.startOffset).map(ujson.read(_)).getOrElse(ujson.Null),
      "end" -> ujson.read(source.endOffset))
  }

  private def worker(config: Settings): Unit = {
    val dir = Path.of(config.checkpointDir)
    val spark = SparkRuntime.session(config, "CrashRecoveryChild")
    val queries = Streaming.buildQueriesWith(spark, config, false, (uri, db) =>
      new PausingRepository(Settings.load().copy(mongoUri = uri, mongoDatabase = db)))
    def progress(name: String, count: Int): StreamingQueryProgress = {
      val q = queries.find(_.name == name).get
      val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
      def inputs = q.recentProgress.filter(_.numInputRows > 0)
      while (inputs.length < count && System.nanoTime() < end) {
        queries.foreach(query => query.exception.foreach(e => throw e))
        Thread.sleep(100)
      }
      require(inputs.length == count, s"Unexpected progress for $name")
      inputs.last
    }
    val seed = Obj.from(Seq(catalogue, windows).map(name => name -> evidence(progress(name, 1))))
    Files.createFile(dir.resolve("seeded"))
    require(paused.await(90, TimeUnit.SECONDS), "No interruption point")
    val second = evidence(progress(windows, 2))
    Files.writeString(dir.resolve("before.json"), Obj("seed" -> seed, "windows" -> second).render())
    Files.createFile(dir.resolve("ready"))
    Thread.sleep(180000)
  }

  private def interrupt(config: Settings, token: String, publishSecond: () => Unit): (Value, Int) = {
    val dir = Path.of(config.checkpointDir)
    val java = Path.of(System.getProperty("java.home"), "bin", "java").toString
    val child = new ProcessBuilder(java, "@infra/jvm.options", "-Xmx1500m", "-XX:ActiveProcessorCount=4",
      "-cp", System.getProperty("java.class.path"), "scholarshipmap.CrashRecovery", "child", token)
      .redirectErrorStream(true).redirectOutput(dir.resolve("child.log").toFile).start()
    def await(file: String): Unit = {
      val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
      while (child.isAlive && !Files.exists(dir.resolve(file)) && System.nanoTime() < end) Thread.sleep(100)
      require(child.isAlive && Files.exists(dir.resolve(file)), s"Child failed before $file. See $dir/child.log")
    }
    try {
      await("seeded")
      publishSecond()
      await("ready")
      child.destroyForcibly()
      require(child.waitFor(30, TimeUnit.SECONDS) && child.exitValue != 0)
      ujson.read(Files.readString(dir.resolve("before.json"))) -> child.exitValue
    } finally if (child.isAlive) child.destroyForcibly()
  }

  def main(args: Array[String]): Unit = {
    require(sys.env.get("SM_TEST_SERVICES").contains("1"), "Requires test Kafka and MongoDB")
    if (args.length == 2 && args.head == "child") return worker(settings(args.last))
    require(args.isEmpty)
    val token = UUID.randomUUID().toString.replace("-", "").take(12)
    val config = settings(token)
    val dir = Path.of(config.checkpointDir)
    Files.createDirectories(dir.getParent)
    Files.createDirectory(dir)
    KafkaTransport.ensureTopics(config, Seq(config.kafkaTopic))
    Using.resources(new MongoRepository(config), KafkaTransport.producer(config)) { (repo, producer) =>
      repo.ensureIndexes()
      def publish(index: Int) = {
        val position = KafkaTransport.publish(producer, config.kafkaTopic, "one-partition", events(index).render())
        require(position.offset == index)
        position
      }
      def audit(index: Int) = repo.db.getCollection("ingest_events")
        .find(new Document("_id", events(index)("event_id").str)).first()
      def count(name: String) = repo.db.getCollection(name).countDocuments()
      def window = repo.db.getCollection("stream_windows").find().first().getLong("count").longValue
      val seed = publish(0)
      val (before, exit) = interrupt(config, token, () => { publish(1); () })
      val checkpoint = Streaming.checkpointPath(config).resolve("catalogue")
      val saved = before("seed")(windows)
      require(saved("id") == before("windows")("id") && saved("run") == before("windows")("run"))
      require(saved("end") == before("windows")("start") && saved("end") == before("seed")(catalogue)("end"))
      val batch = before("seed")(catalogue)("batch").num.toInt + 1
      require(Files.exists(checkpoint.resolve(s"commits/${batch - 1}")) &&
        Files.exists(checkpoint.resolve(s"offsets/$batch")) && !Files.exists(checkpoint.resolve(s"commits/$batch")))
      val recordsBefore = count("scholarships")
      val auditsBefore = count("ingest_events")
      val windowBefore = window
      require(recordsBefore == 2 && count("source_records") == 2 && auditsBefore == 1)
      val interrupted = repo.get("interrupted").get
      val first = audit(0)
      StreamingScenario.verifyAppliedAudit(first, seed)
      require(interrupted("last_event_id") == events(1)("event_id") && audit(1) == null && windowBefore == 2)
      val last = publish(2)
      val start = System.nanoTime()
      val spark = SparkRuntime.session(config, "CrashRecoveryRestart")
      val after = try {
        val queries = Streaming.buildQueries(spark, config, availableNow = true)
        Obj.from(queries.map { q =>
          require(q.awaitTermination(180000), s"Timeout for ${q.name}")
          val inputs = q.recentProgress.filter(_.numInputRows > 0).map(evidence)
          val saved = if (q.name == catalogue) before("seed")(catalogue) else before("windows")
          require(saved("id").str == q.id.toString && saved("run").str != q.runId.toString)
          require(inputs.head("start") == saved("end") && inputs.forall(_("rows").num == 1))
          require(inputs.sliding(2).forall(pair => pair.length == 1 || pair.head("end") == pair.last("start")))
          require(inputs.last("end")(config.kafkaTopic)(last.partition.toString).num == 3)
          q.name -> Arr.from(inputs)
        })
      } finally spark.stop()
      val duration = (System.nanoTime() - start) / 1e9
      require(after(catalogue).arr.size == 2 && after(windows).arr.size == 1)
      require(after(catalogue)(0)("batch").num == batch && Files.exists(checkpoint.resolve(s"commits/$batch")))
      require(after(catalogue)(0)("end") == before("windows")("end") &&
        after(catalogue)(1)("end") == after(windows)(0)("end"))
      require(count("scholarships") == 3 && count("source_records") == 3 && count("ingest_events") == 3)
      require(count("invalid_events") == 0 && count("stream_windows") == 1 && window == 3)
      require(repo.get("interrupted").contains(interrupted) && first == audit(0))
      StreamingScenario.verifyAppliedAudit(audit(2), last)
      val retry = audit(1)
      val position = retry.get("transport", classOf[Document])
      require(position.getString("topic") == config.kafkaTopic &&
        position.getDouble("partition") == seed.partition.toDouble && position.getDouble("offset") == 1.0)
      require(!retry.getBoolean("applied"), "Already stored row should survive retry without a second write")
      val report = Obj("status" -> "passed", "completed_at" -> Instant.now().toString, "spark" -> spark.version,
        "topic" -> config.kafkaTopic, "database" -> config.mongoDatabase, "child_exit" -> exit,
        "before" -> before, "interrupted_catalogue_batch" -> batch, "catalogue_commit_missing_at_crash" -> true,
        "audits_at_crash" -> auditsBefore.toInt, "records_at_crash" -> recordsBefore.toInt,
        "window_at_crash" -> windowBefore.toInt, "resumed_inputs" -> after,
        "driver_start_through_drain_and_stop_seconds" -> duration, "retry_applied" -> retry.getBoolean("applied").booleanValue,
        "interrupted_record_unchanged" -> true, "audits" -> count("ingest_events").toInt,
        "records" -> count("scholarships").toInt, "invalid" -> count("invalid_events").toInt, "window" -> window.toInt)
      println(Files.writeString(dir.resolve("report.json"), report.render(indent = 2) + "\n"))
    }
  }
}
