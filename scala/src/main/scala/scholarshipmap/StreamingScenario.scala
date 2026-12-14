package scholarshipmap

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.{Instant, ZoneOffset}
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.apache.kafka.clients.producer.{KafkaProducer, RecordMetadata}
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.streaming.StreamingQueryProgress
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.Using

/** Explicit synthetic integration scenario. Each experiment gets its own retained demo namespace. */
object StreamingScenario {
  def main(args: Array[String]): Unit = println(run(Settings.load()).render(indent = 2))

  private[scholarshipmap] def publish(kafka: KafkaProducer[String, String], topic: String, event: ujson.Obj): RecordMetadata =
    KafkaTransport.publish(kafka, topic, event("scholarship")("id").str, event.render())

  private[scholarshipmap] def verifyAppliedAudit(audit: Document, position: RecordMetadata): Unit = {
    require(audit != null && java.lang.Boolean.TRUE == audit.getBoolean("applied"), "MongoDB did not confirm the catalogue write")
    val transport = audit.get("transport", classOf[Document])
    require(transport != null && transport.getString("topic") == position.topic() &&
      transport.get("partition", classOf[Number]).intValue() == position.partition() &&
      transport.get("offset", classOf[Number]).longValue() == position.offset(), "MongoDB audit has the wrong Kafka position")
  }

  private def verifyResumedOffsets(previous: StreamingQueryProgress, resumed: StreamingQueryProgress,
                                   position: RecordMetadata): ujson.Obj = {
    require(previous.id == resumed.id && previous.runId != resumed.runId, s"${resumed.name} did not start a new run from its checkpoint")
    require(resumed.numInputRows == 1 && previous.sources.length == 1 && resumed.sources.length == 1,
      s"${resumed.name} did not read exactly one new Kafka message")
    val previousEnd = ujson.read(previous.sources.head.endOffset)
    val resumedStart = ujson.read(resumed.sources.head.startOffset)
    val resumedEnd = ujson.read(resumed.sources.head.endOffset)
    require(previousEnd == resumedStart, s"${resumed.name} did not resume from its saved Kafka offsets")
    val partition = position.partition().toString
    require(resumedStart(position.topic())(partition).num == position.offset().toDouble &&
      resumedEnd(position.topic())(partition).num == position.offset().toDouble + 1,
      s"${resumed.name} did not consume the new message at the expected position")
    ujson.Obj("query_id" -> resumed.id.toString, "previous_query_id" -> previous.id.toString, "previous_run_id" -> previous.runId.toString,
      "resumed_run_id" -> resumed.runId.toString, "previous_end_offsets" -> previousEnd,
      "resumed_start_offsets" -> resumedStart, "resumed_end_offsets" -> resumedEnd)
  }

  private def phase(spark: SparkSession, config: Settings): Map[String, StreamingQueryProgress] = {
    val queries = Streaming.buildQueries(spark, config, availableNow = true)
    try {
      queries.foreach(q => require(q.awaitTermination(180000), s"Query ${q.name} timed out"))
      queries.flatMap(q => q.recentProgress.filter(_.numInputRows > 0).lastOption.map(q.name -> _)).toMap
    } finally queries.filter(_.isActive).foreach(_.stop())
  }

  private def formatStart(time: Instant): String =
    DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(time)

  private def withServices[A](config: Settings)(body: (MongoRepository, KafkaProducer[String, String]) => A): A = {
    require(config.kafkaTopic.endsWith(".demo") && config.mongoDatabase.endsWith("_demo"))
    KafkaTransport.ensureTopics(config, Seq(config.kafkaTopic))
    Using.resources(new MongoRepository(config), KafkaTransport.producer(config)) { (repo, kafka) =>
      repo.ensureIndexes()
      body(repo, kafka)
    }
  }

  def run(baseConfig: Settings): ujson.Value = {
    val token = UUID.randomUUID().toString.replace("-", "").take(12)
    val directory = baseConfig.root.resolve(s".runtime/scenarios/scala-$token")
    def isolated(id: String, checkpoints: String): Settings = baseConfig.copy(
      mongoDatabase = s"scholarshipmap_${id}_scala_test_demo", kafkaTopic = s"scholarships.scala.scenario.$id.demo",
      checkpointDir = directory.resolve(checkpoints).toString)

    val config = isolated(token, "checkpoints")
    val sample = Replay.snapshotRecords(baseConfig.root.resolve("data/sample.jsonl").toString)._2.head
    val report = withServices(config) { (repo, kafka) =>
      new StreamingScenario(config, repo, kafka, token, sample).verify()
    }

    // The watermark test jumps 20 minutes into the future. Time the live trigger against fresh state.
    val timing = isolated(token + "_latency", "latency-checkpoints")
    report("observation_to_confirmed_storage") = withServices(timing) { (repo, kafka) =>
      StreamingLatency.measure(timing, repo, kafka, sample, token)
    }
    report("completed_at") = Instant.now().toString
    Files.writeString(directory.resolve("report.json"), report.render(indent = 2), StandardCharsets.UTF_8)
    report
  }
}

/** One isolated fixture shared by the duplicate, restart, lateness and replay checks. */
private final class StreamingScenario(config: Settings, repo: MongoRepository,
    kafka: KafkaProducer[String, String], token: String, sample: ujson.Obj) {
  import StreamingScenario.{formatStart, phase, publish, verifyAppliedAudit, verifyResumedOffsets}

  private def fixture(suffix: String, title: String): ujson.Obj = {
    val id = s"scala-scenario-$token-$suffix"
    ujson.Obj.from(sample.obj.toSeq ++ Seq("id" -> ujson.Str(id), "source_record_id" -> ujson.Str(id), "title" -> ujson.Str(title)))
  }

  private val main = fixture("main", "Explicit Scala replay scenario: original")
  private val updated = fixture("main", "Explicit Scala replay scenario: updated")
  private val lateRecord = fixture("late", main("title").str)
  private val windowStart = Instant.ofEpochSecond(Instant.now().getEpochSecond / 300 * 300)
  private val base = windowStart.plusSeconds(30)
  private val windows = repo.db.getCollection("stream_windows")
  private val audits = repo.db.getCollection("ingest_events")
  private def stored = repo.get(main("id").str).get

  private def event(award: ujson.Obj, seconds: Long, kind: String = "discovered"): ujson.Obj =
    Events.make(award, base.plusSeconds(seconds), kind, "replay", Some(token))

  private def windowDoc(kind: String, start: Instant): Option[Document] = {
    val key = Streaming.windowKey(main("source_id").str, kind, formatStart(start))
    Option(windows.find(new Document("_id", key)).first())
  }

  private val first = event(main, 0)
  private val originalAuditKey = new Document("_id", first("event_id").str)
  private def discoveryCount = windowDoc("discovered", windowStart).get.getLong("count")

  private def seed(spark: SparkSession): Map[String, StreamingQueryProgress] = {
    val original = publish(kafka, config.kafkaTopic, first)
    publish(kafka, config.kafkaTopic, first)
    KafkaTransport.publish(kafka, config.kafkaTopic, "invalid-json", "{malformed-json")
    val mismatch = ujson.read(first.render())
    mismatch("source_id") = "source-mismatch"
    KafkaTransport.publish(kafka, config.kafkaTopic, "invalid-schema", mismatch.render())
    val progress = phase(spark, config)
    require(repo.db.getCollection("scholarships").countDocuments() == 1 && audits.countDocuments() == 1)
    require(repo.db.getCollection("invalid_events").countDocuments() == 2, "Expected two quarantined messages")
    verifyAppliedAudit(audits.find(originalAuditKey).first(), original)
    require(discoveryCount == 2L, "Both valid deliveries must count")
    progress
  }

  private def recover(spark: SparkSession, previousApp: String, before: Map[String, StreamingQueryProgress],
                      resumed: ujson.Obj, position: RecordMetadata): ujson.Obj = {
    val originalAudit = audits.find(originalAuditKey).first()
    val addedAt = stored("added_at")
    val after = phase(spark, config)
    require(before.size == 2 && after.keySet == before.keySet, "Both queries must report progress")
    val offsets = ujson.Obj.from(before.toSeq.sortBy(_._1).map { case (name, previous) =>
      name -> verifyResumedOffsets(previous, after(name), position)
    })
    require(audits.countDocuments() == 2 && audits.find(originalAuditKey).first() == originalAudit)
    verifyAppliedAudit(audits.find(new Document("_id", resumed("event_id").str)).first(), position)
    require(repo.db.getCollection("scholarships").countDocuments() == 1 &&
      stored("last_event_id") == resumed("event_id") && stored("added_at") == addedAt)
    require(discoveryCount == 3L, "The checkpoint must restore two observations before counting the new one")
    val checkpoint = config.root.toAbsolutePath.normalize().relativize(Streaming.checkpointPath(config)).toString.replace('\\', '/')
    ujson.Obj("checkpoint" -> checkpoint,
      "previous_spark_app_id" -> previousApp, "resumed_spark_app_id" -> spark.sparkContext.applicationId,
      "queries" -> offsets, "new_audit_id" -> resumed("event_id").str, "unique_audits_before" -> 1,
      "unique_audits_after" -> 2, "window_start" -> formatStart(windowStart), "window_count_before" -> 2, "window_count_after" -> 3)
  }

  private def verifyWatermark(spark: SparkSession): ujson.Obj = {
    val addedAt = stored("added_at")
    publish(kafka, config.kafkaTopic, event(updated, 1200, "updated"))
    phase(spark, config)
    require(stored("title") == updated("title") && stored("added_at") == addedAt)

    // A separate batch arrives eight event-time minutes behind the newest observation.
    val delayed = event(main, 720, "updated")
    delayed("observed_at") = ujson.Num(base.plusSeconds(720).getEpochSecond.toDouble)
    publish(kafka, config.kafkaTopic, delayed)
    val open = phase(spark, config)("source_observation_windows")
    val eligible = windowDoc("updated", windowStart.plusSeconds(600))
      .getOrElse(throw new IllegalStateException("The eight-minute-late update should still count"))
    require(eligible.getLong("count") == 1 && open.stateOperators.forall(_.numRowsDroppedByWatermark == 0))
    require(stored("title") == updated("title"), "An older title overwrote a newer observation")
    require(audits.find(new Document("_id", delayed("event_id").str)).first().getBoolean("applied") == false)

    // A different scholarship is forty minutes behind. Only its metric should be lost.
    publish(kafka, config.kafkaTopic, event(lateRecord, -1200))
    val expired = phase(spark, config)("source_observation_windows")
    val dropped = expired.stateOperators.map(_.numRowsDroppedByWatermark).sum
    val watermark = expired.eventTime.get("watermark")
    require(Instant.parse(watermark) == base.plusSeconds(600), "Expected max observation time minus ten minutes")
    require(dropped == 1 && windowDoc("discovered", windowStart.minusSeconds(1200)).isEmpty,
      "The expired window should be absent and Spark should report one dropped row")
    require(repo.get(lateRecord("id").str).nonEmpty && discoveryCount == 3L)
    require(repo.db.getCollection("scholarships").countDocuments() == 2 && audits.countDocuments() == 5)
    ujson.Obj("width" -> ObservationWindows.Width, "delay" -> ObservationWindows.Delay,
      "watermark" -> watermark, "latest_observed_at" -> base.plusSeconds(1200).toString,
      "accepted_observed_at" -> base.plusSeconds(720).toString, "accepted_count" -> eligible.getLong("count").toInt,
      "excluded_observed_at" -> base.minusSeconds(1200).toString, "dropped" -> dropped.toInt)
  }

  private def verifySnapshot(): String = {
    val insights = Batch.run(config).obj
    val snapshotRun = insights("snapshot_run_id").str
    require(insights("total_listings").num == 2, "Spark SQL aggregate count disagrees")
    require(repo.insightRecords(ujson.Obj(), snapshotRun).size == 2, "SQL source snapshot is incomplete")
    val before = repo.insightRecords(ujson.Obj("id" -> main("id")), snapshotRun).head("title")
    val later = fixture("main", "Explicit Scala replay scenario: after snapshot")
    repo.applyEvent(Events.make(later, base.plusSeconds(2400), "updated", "replay", Some(token)))
    require(repo.insightRecords(ujson.Obj("id" -> main("id")), snapshotRun).head("title") == before,
      "Personalized SQL source run changed with live catalogue")
    snapshotRun
  }

  private def verifyReplay(): Unit = {
    // Replay retries must reuse the same base instant/event identities and
    // reject reusing an ID with another rate before publishing.
    val replaySnapshot = config.root.resolve(s".runtime/scenarios/scala-$token/replay.jsonl")
    Files.createDirectories(replaySnapshot.getParent)
    Files.writeString(replaySnapshot, main.render() + "\n" + lateRecord.render() + "\n", StandardCharsets.UTF_8)
    val replay1 = Replay.run(config, replaySnapshot.toString, 1000.0, Some(s"retry-$token"))
    val replay2 = Replay.run(config, replaySnapshot.toString, 1000.0, Some(s"retry-$token"))
    require(replay1("snapshot_sha256") == replay2("snapshot_sha256"), "Replay snapshot hash changed")
    var refused = false
    try Replay.run(config, replaySnapshot.toString, 999.0, Some(s"retry-$token")) catch { case _: IllegalArgumentException => refused = true }
    require(refused, "Replay run ID accepted another rate")
    val changedSnapshot = replaySnapshot.resolveSibling("different-replay.jsonl")
    Files.writeString(changedSnapshot, updated.render() + "\n", StandardCharsets.UTF_8)
    var hashRefused = false
    try Replay.run(config, changedSnapshot.toString, 1000.0, Some(s"retry-$token")) catch { case _: IllegalArgumentException => hashRefused = true }
    require(hashRefused, "Replay run ID accepted another snapshot hash")
    // Exercise the public runner, including its two-query runtime heartbeat.
    Streaming.run(config, availableNow = true)
    require(repo.db.getCollection("ingest_events").countDocuments(new Document("run_id", s"retry-$token")) == 2,
      "Replay retry produced another unique event")
    val replayEvents = repo.db.getCollection("ingest_events").find(new Document("run_id", s"retry-$token")).sort(new Document("observed_at", 1)).iterator()
    try {
      val firstTime = replayEvents.next().getDate("observed_at").getTime
      val secondTime = replayEvents.next().getDate("observed_at").getTime
      require(secondTime - firstTime == 1, "Replay event-time cadence did not preserve 1000 records/second")
    } finally replayEvents.close()
    val runtime = repo.db.getCollection("pipeline_status").find(new Document("_id", "runtime")).first()
    require(runtime != null && runtime.getString("status") == "stopped" && runtime.getDate("last_heartbeat_at") != null,
      "Streaming runner did not persist its runtime heartbeat and stopped state")
    require(runtime.getList("registered_queries", classOf[String]).size() >= 2,
      "Runtime heartbeat does not identify both real streaming queries")
  }

  def verify(): ujson.Obj = {
    val original = SparkRuntime.session(config, "ScholarshipMapScalaIntegrationScenario")
    val context = original.sparkContext
    val started = System.nanoTime()
    val (before, firstLatency) = try {
      val progress = seed(original)
      (progress, (System.nanoTime() - started).toDouble / 1e9)
    } finally original.stop()
    require(context.isStopped, "Original Spark context is still running")
    val resumed = event(main, 1)
    val position = publish(kafka, config.kafkaTopic, resumed)
    val spark = SparkRuntime.session(config, "ScholarshipMapScalaIntegrationScenarioRestarted")
    val sparkVersion = spark.version
    val (restartProof, watermark) = try {
      require(spark.sparkContext ne context, "Expected a fresh Spark context")
      val restart = recover(spark, context.applicationId, before, resumed, position)
      (restart, verifyWatermark(spark))
    } finally spark.stop()

    val snapshotRun = verifySnapshot()
    verifyReplay()
    ujson.Obj("status" -> "passed", "mode" -> "explicit_scala_replay_integration_scenario", "run_id" -> token,
      "database" -> config.mongoDatabase, "topic" -> config.kafkaTopic, "spark_version" -> sparkVersion,
      "producer_to_storage_seconds" -> firstLatency, "windows" -> watermark,
      "restart" -> restartProof, "catalogue_records" -> 2, "streamed_unique_events_before_snapshot" -> 5,
      "invalid_records" -> 2, "rows_dropped_by_watermark" -> watermark("dropped"), "snapshot_run_id" -> snapshotRun,
      "checks" -> ujson.Arr("real Kafka input", "duplicate idempotency", "invalid JSON and schema quarantine", "update ordering",
        "immutable added_at", "eight-minute delay counted with numeric time", "late catalogue preservation", "late metric exclusion", "real Mongo sink", "Spark SQL Mongo read",
        "immutable personalized source snapshot", "deterministic replay retry", "replay run hash/rate verification", "runtime heartbeat",
        "Kafka offsets and query identity restored after Spark restart", "window count preserved after Spark restart",
        "observation-to-confirmed-storage latency measured for 30 events"))
  }
}
