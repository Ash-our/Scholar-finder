package scholarshipmap

import java.nio.file.{Files, Path}
import java.time.{Instant, ZoneOffset}
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.apache.kafka.clients.producer.{KafkaProducer, RecordMetadata}
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.streaming.StreamingQueryProgress
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.Using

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

  private def formatStart(time: Instant): String =
    DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(time)

  def run(baseConfig: Settings): ujson.Value = {
    val token = UUID.randomUUID().toString.replace("-", "").take(12)
    val directory = baseConfig.root.resolve(s".runtime/scenarios/scala-$token")
    val sample = Replay.snapshotRecords(baseConfig.root.resolve("data/sample.jsonl").toString)._2.head

    def experiment(id: String, checkpoints: String)
                  (run: (Settings, MongoRepository, KafkaProducer[String, String]) => ujson.Obj): ujson.Obj = {
      val config = baseConfig.copy(mongoDatabase = s"scholarshipmap_${id}_scala_test_demo",
        kafkaTopic = s"scholarships.scala.scenario.$id.demo", checkpointDir = directory.resolve(checkpoints).toString)
      require(config.kafkaTopic.endsWith(".demo") && config.mongoDatabase.endsWith("_demo"))
      KafkaTransport.ensureTopics(config, Seq(config.kafkaTopic))
      Using.resources(new MongoRepository(config), KafkaTransport.producer(config)) { (repo, kafka) =>
        repo.ensureIndexes()
        run(config, repo, kafka)
      }
    }

    val report = experiment(token, "checkpoints") { (config, repo, kafka) =>
      new StreamingScenario(config, repo, kafka, token, sample).verify()
    }
    report("observation_to_confirmed_storage") = experiment(token + "_latency", "latency-checkpoints") {
      (config, repo, kafka) => StreamingLatency.measure(config, repo, kafka, sample, token)
    }
    report("completed_at") = Instant.now().toString
    Files.writeString(directory.resolve("report.json"), report.render(indent = 2))
    report
  }
}

private final class StreamingScenario(config: Settings, repo: MongoRepository,
    kafka: KafkaProducer[String, String], token: String, sample: ujson.Obj) {
  import StreamingScenario.{formatStart, verifyAppliedAudit, verifyResumedOffsets}

  private type Progress = Map[String, StreamingQueryProgress]
  private def phase(spark: SparkSession): Progress = {
    val queries = Streaming.buildQueries(spark, config, availableNow = true)
    try queries.map { query =>
      require(query.awaitTermination(180000), s"Query ${query.name} timed out")
      val latest = query.recentProgress.findLast(_.numInputRows > 0)
      query.name -> latest.getOrElse(throw new IllegalStateException(s"No input for ${query.name}"))
    }.toMap
    finally queries.filter(_.isActive).foreach(_.stop())
  }

  private def fixture(suffix: String, title: String): ujson.Obj = {
    val id = s"scala-scenario-$token-$suffix"
    ujson.Obj.from(sample.obj.toSeq ++ Seq("id" -> ujson.Str(id), "source_record_id" -> ujson.Str(id), "title" -> ujson.Str(title)))
  }

  private val award = fixture("main", "Explicit Scala replay scenario: original")
  private val updated = fixture("main", "Explicit Scala replay scenario: updated")
  private val lateRecord = fixture("late", award("title").str)
  private val windowStart = Instant.ofEpochSecond(Instant.now().getEpochSecond / 300 * 300)
  private val base = windowStart.plusSeconds(30)
  private val windows = repo.db.getCollection("stream_windows")
  private val audits = repo.db.getCollection("ingest_events")
  private def stored = repo.get(award("id").str).get

  private def event(award: ujson.Obj, seconds: Long, kind: String = "discovered"): ujson.Obj =
    Events.make(award, base.plusSeconds(seconds), kind, "replay", Some(token))

  private def windowDoc(kind: String, start: Instant): Option[Document] = {
    val key = ObservationWindows.key(award("source_id").str, kind, formatStart(start))
    Option(windows.find(new Document("_id", key)).first())
  }

  private val first = event(award, 0)
  private def send(event: ujson.Obj) = StreamingScenario.publish(kafka, config.kafkaTopic, event)
  private def audit(event: ujson.Obj) = audits.find(new Document("_id", event("event_id").str)).first()
  private def scholarshipCount = repo.db.getCollection("scholarships").countDocuments()
  private def discoveryCount = windowDoc("discovered", windowStart).get.getLong("count")

  private def seed(spark: SparkSession): Progress = {
    val original = send(first)
    send(first)
    KafkaTransport.publish(kafka, config.kafkaTopic, "invalid-json", "{malformed-json")
    val mismatch = ujson.Obj.from(first.obj)
    mismatch("source_id") = "source-mismatch"
    KafkaTransport.publish(kafka, config.kafkaTopic, "invalid-schema", mismatch.render())
    val progress = phase(spark)
    require(scholarshipCount == 1 && audits.countDocuments() == 1)
    require(repo.db.getCollection("invalid_events").countDocuments() == 2, "Expected two quarantined messages")
    verifyAppliedAudit(audit(first), original)
    require(discoveryCount == 2L, "Both valid deliveries must count")
    progress
  }

  private def recover(spark: SparkSession, previousApp: String, before: Progress,
                      resumed: ujson.Obj, position: RecordMetadata): ujson.Obj = {
    val originalAudit = audit(first)
    val addedAt = stored("added_at")
    val after = phase(spark)
    require(before.size == 2 && after.keySet == before.keySet, "Both queries must report progress")
    val offsets = ujson.Obj.from(before.toSeq.sortBy(_._1).map { case (name, previous) =>
      name -> verifyResumedOffsets(previous, after(name), position)
    })
    require(audits.countDocuments() == 2 && audit(first) == originalAudit)
    verifyAppliedAudit(audit(resumed), position)
    require(scholarshipCount == 1 &&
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
    send(event(updated, 1200, "updated"))
    phase(spark)
    require(stored("title") == updated("title") && stored("added_at") == addedAt)

    val delayed = event(award, 720, "updated")
    delayed("observed_at") = ujson.Num(base.plusSeconds(720).getEpochSecond.toDouble)
    send(delayed)
    val open = phase(spark)("source_observation_windows")
    val eligible = windowDoc("updated", windowStart.plusSeconds(600))
      .getOrElse(throw new IllegalStateException("The eight-minute-late update should still count"))
    require(eligible.getLong("count") == 1 && open.stateOperators.forall(_.numRowsDroppedByWatermark == 0))
    require(stored("title") == updated("title"), "An older title overwrote a newer observation")
    require(audit(delayed).getBoolean("applied") == false)

    send(event(lateRecord, -1200))
    val expired = phase(spark)("source_observation_windows")
    val dropped = expired.stateOperators.map(_.numRowsDroppedByWatermark).sum
    val watermark = expired.eventTime.get("watermark")
    require(Instant.parse(watermark) == base.plusSeconds(600), "Expected max observation time minus ten minutes")
    require(dropped == 1 && windowDoc("discovered", windowStart.minusSeconds(1200)).isEmpty,
      "The expired window should be absent and Spark should report one dropped row")
    require(repo.get(lateRecord("id").str).nonEmpty && discoveryCount == 3L)
    require(scholarshipCount == 2 && audits.countDocuments() == 5)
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
    def snapshotTitle = repo.insightRecords(ujson.Obj("id" -> award("id")), snapshotRun).head("title")
    val before = snapshotTitle
    val later = fixture("main", "Explicit Scala replay scenario: after snapshot")
    repo.applyEvent(event(later, 2400, "updated"))
    require(snapshotTitle == before, "Personalized SQL source run changed with live catalogue")
    snapshotRun
  }

  private def verifyReplay(): Unit = {
    val runId = s"retry-$token"
    val snapshot = Path.of(config.checkpointDir).resolveSibling("replay.jsonl")
    Files.writeString(snapshot, award.render() + "\n" + lateRecord.render() + "\n")
    def replay(file: Path = snapshot, rate: Double = 1000) = Replay.run(config, file.toString, rate, Some(runId))
    def reject(change: String)(attempt: => ujson.Value): Unit = {
      try {
        attempt
        throw new IllegalStateException(s"Replay run ID accepted another $change")
      } catch { case _: IllegalArgumentException => () }
    }

    val original = replay()
    require(original("snapshot_sha256") == replay()("snapshot_sha256"), "Replay snapshot hash changed")
    reject("rate")(replay(rate = 999))
    val changed = Files.writeString(snapshot.resolveSibling("different-replay.jsonl"), updated.render() + "\n")
    reject("snapshot hash")(replay(changed))

    Streaming.run(config, availableNow = true)
    val records = audits.find(new Document("run_id", runId)).sort(new Document("observed_at", 1))
    val times = Using.resource(records.iterator())(_.asScala.map(_.getDate("observed_at").getTime).toVector)
    require(times.size == 2, "Replay retry changed the unique event count")
    require(times.last - times.head == 1, "Expected a 1 ms gap at 1000 records/second")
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
    val resumed = event(award, 1)
    val position = send(resumed)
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
