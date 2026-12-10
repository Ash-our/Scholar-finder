package scholarshipmap

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.{Instant, ZoneOffset}
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.apache.kafka.clients.producer.{KafkaProducer, ProducerRecord, RecordMetadata}
import org.apache.spark.sql.streaming.StreamingQueryProgress
import org.bson.Document
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._

/** Explicit synthetic integration scenario. Every write uses a fresh retained demo namespace. */
object StreamingScenario {
  def main(args: Array[String]): Unit = println(run(Settings.load()).render(indent = 2))

  private def publish(kafka: KafkaProducer[String, String], topic: String, event: ujson.Obj): RecordMetadata =
    kafka.send(new ProducerRecord[String, String](topic, event("scholarship")("id").str, event.render())).get(30, TimeUnit.SECONDS)

  private def verifyAppliedAudit(audit: Document, position: RecordMetadata): Unit = {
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
    ujson.Obj("query_id" -> resumed.id.toString, "previous_run_id" -> previous.runId.toString,
      "resumed_run_id" -> resumed.runId.toString, "previous_end_offsets" -> previousEnd,
      "resumed_start_offsets" -> resumedStart, "resumed_end_offsets" -> resumedEnd)
  }

  private case class LatencyProbe(eventId: String, observedAt: Instant, startedAt: Long, position: RecordMetadata)

  private def measureLatency(config: Settings, repo: MongoRepository, kafka: KafkaProducer[String, String],
                             template: ujson.Obj, token: String): ujson.Obj = {
    val spark = SparkRuntime.session(config, "ScholarshipMapScalaLatencyScenario")
    val audits = repo.db.getCollection("ingest_events")
    val catalogue = repo.db.getCollection("scholarships")
    val intervalMs = 25L
    def send(index: Int): LatencyProbe = {
      val record = ujson.Obj.from(template.obj.toSeq)
      val id = s"scala-scenario-$token-latency-$index"
      record("id") = id
      record("source_record_id") = id
      val observedAt = Instant.now()
      val startedAt = System.nanoTime()
      val event = Events.make(record, observedAt, mode = "replay", runId = Some(s"latency-$token"))
      LatencyProbe(event("event_id").str, observedAt, startedAt, publish(kafka, config.kafkaTopic, event))
    }

    try {
      val queries = Streaming.buildQueries(spark, config)
      def confirm(probes: Seq[LatencyProbe]): Seq[ujson.Obj] = {
        val pending = mutable.Map.from(probes.map(p => p.eventId -> p))
        val confirmed = mutable.Map.empty[String, ujson.Obj]
        val pollingStarted = System.nanoTime()
        while (pending.nonEmpty && System.nanoTime() - pollingStarted < TimeUnit.SECONDS.toNanos(90)) {
          queries.foreach(query => query.exception.foreach(error => throw error))
          val filter = new Document("_id", new Document("$in", pending.keys.toVector.asJava))
          val cursor = audits.find(filter).iterator()
          try cursor.asScala.foreach { audit =>
            val confirmedAt = Instant.now()
            val completedAt = System.nanoTime()
            val probe = pending.remove(audit.getString("_id")).get
            verifyAppliedAudit(audit, probe.position)
            confirmed(probe.eventId) = ujson.Obj("event_id" -> probe.eventId, "observed_at" -> probe.observedAt.toString,
              "confirmed_at" -> confirmedAt.toString, "seconds" -> ((completedAt - probe.startedAt).toDouble / 1e9))
          } finally cursor.close()
          if (pending.nonEmpty) Thread.sleep(intervalMs)
        }
        require(pending.isEmpty, s"Timed out confirming ${pending.size} latency probes in MongoDB")
        val eventIds = new Document("$in", probes.map(_.eventId).asJava)
        require(catalogue.countDocuments(new Document("last_event_id", eventIds)) == probes.size,
          "A latency probe's audit did not correspond to a saved catalogue row")
        probes.map(p => confirmed(p.eventId))
      }

      confirm(Seq(send(0))) // Warm up the already-running stream before timing.
      val samples = (1 to 30).grouped(10).toVector.flatMap(wave => confirm(wave.map(send).toVector))
      val sorted = samples.map(_("seconds").num).sorted
      val middle = sorted.size / 2
      val median = (sorted(middle - 1) + sorted(middle)) / 2
      ujson.Obj("sample_count" -> samples.size, "median_seconds" -> median,
        "p95_seconds" -> sorted(math.ceil(0.95 * sorted.size).toInt - 1),
        "p95_method" -> "nearest rank", "poll_interval_ms" -> ujson.Num(intervalMs.toDouble),
        "measurement" -> "Elapsed time from event observation to first MongoDB read confirming an applied audit after catalogue writes",
        "samples" -> ujson.Arr.from(samples))
    } finally {
      try spark.streams.active.foreach(_.stop())
      finally spark.stop()
    }
  }

  def run(baseConfig: Settings): ujson.Value = {
    val token = UUID.randomUUID().toString.replace("-", "").take(12)
    val config = baseConfig.copy(mongoDatabase = s"scholarshipmap_${token}_scala_test_demo",
      kafkaTopic = s"scholarships.scala.scenario.$token.demo",
      checkpointDir = baseConfig.root.resolve(s".runtime/scenarios/scala-$token/checkpoints").toString)
    Replay.ensureTopic(config, config.kafkaTopic)
    val repo = new MongoRepository(config)
    repo.ensureIndexes()
    val source = baseConfig.root.resolve("data/sample.jsonl")
    val sample = Replay.snapshotRecords(source.toString)._2.head
    def cloneRecord(record: ujson.Obj): ujson.Obj = ujson.read(record.render()).obj match { case obj => ujson.Obj.from(obj) }
    val main = cloneRecord(sample)
    main("id") = s"scala-scenario-$token-main"
    main("source_record_id") = s"scala-scenario-$token-main"
    main("title") = "Explicit Scala replay scenario: original"
    val windowStart = Instant.ofEpochSecond(Instant.now().getEpochSecond / 300 * 300)
    val base = windowStart.plusSeconds(30)
    val first = Events.make(main, base, mode = "replay", runId = Some(token))
    val resumed = Events.make(main, base.plusSeconds(1), mode = "replay", runId = Some(token))
    val updated = cloneRecord(main)
    updated("title") = "Explicit Scala replay scenario: updated"
    val second = Events.make(updated, base.plusSeconds(1200), "updated", "replay", Some(token))
    val lateRecord = cloneRecord(main)
    lateRecord("id") = s"scala-scenario-$token-late"
    lateRecord("source_record_id") = s"scala-scenario-$token-late"
    val late = Events.make(lateRecord, base.minusSeconds(1200), mode = "replay", runId = Some(token))
    val kafka = Replay.producer(config)
    var spark = SparkRuntime.session(config, "ScholarshipMapScalaIntegrationScenario")
    val progress = ArrayBuffer.empty[ujson.Value]
    def phase(): Map[String, StreamingQueryProgress] = {
      val queries = Streaming.buildQueries(spark, config, availableNow = true)
      try {
        queries.foreach(q => require(q.awaitTermination(180000), s"Query ${q.name} timed out"))
        queries.foreach(q => progress ++= q.recentProgress.map(p => ujson.read(p.json)))
        queries.flatMap(q => q.recentProgress.filter(_.numInputRows > 0).lastOption.map(q.name -> _)).toMap
      } finally queries.filter(_.isActive).foreach(_.stop())
    }
    try {
      val measuredStart = System.nanoTime()
      val originalPosition = publish(kafka, config.kafkaTopic, first)
      publish(kafka, config.kafkaTopic, first)
      kafka.send(new ProducerRecord[String, String](config.kafkaTopic, "invalid-json", "{malformed-json")).get(30, TimeUnit.SECONDS)
      val mismatch = ujson.read(first.render())
      mismatch("source_id") = "source-mismatch"
      kafka.send(new ProducerRecord[String, String](config.kafkaTopic, "invalid-schema", mismatch.render())).get(30, TimeUnit.SECONDS)
      val beforeRestart = phase()
      require(repo.db.getCollection("scholarships").countDocuments() == 1, "Duplicate delivery changed catalogue cardinality")
      require(repo.db.getCollection("ingest_events").countDocuments() == 1, "Duplicate delivery changed unique event count")
      require(repo.db.getCollection("invalid_events").countDocuments() == 2, "Invalid JSON/schema was not quarantined")
      val firstLatency = (System.nanoTime() - measuredStart).toDouble / 1e9
      val firstStored = repo.get(main("id").str).get
      val addedAt = firstStored("added_at")
      val audits = repo.db.getCollection("ingest_events")
      val originalAuditKey = new Document("_id", first("event_id").str)
      val originalAudit = audits.find(originalAuditKey).first()
      verifyAppliedAudit(originalAudit, originalPosition)
      val startText = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(windowStart)
      val windowKey = new Document("_id", Streaming.windowKey(first("source_id").str, first("event_type").str, startText))
      val windows = repo.db.getCollection("stream_windows")
      val beforeWindow = windows.find(windowKey).first()
      require(beforeWindow != null && beforeWindow.getLong("count") == 2L, "Analytics did not count both valid deliveries")

      val originalContext = spark.sparkContext
      spark.stop()
      require(originalContext.isStopped, "Spark stopped queries without stopping its context")
      val resumedPosition = publish(kafka, config.kafkaTopic, resumed)
      spark = SparkRuntime.session(config, "ScholarshipMapScalaIntegrationScenarioRestarted")
      require(spark.sparkContext ne originalContext, "Spark did not start a new context")
      val afterRestart = phase()
      require(beforeRestart.size == 2 && afterRestart.keySet == beforeRestart.keySet,
        "Both streaming queries must report Kafka progress before and after the restart")
      val offsetProof = ujson.Obj.from(beforeRestart.toSeq.sortBy(_._1).map { case (name, previous) =>
        name -> verifyResumedOffsets(previous, afterRestart(name), resumedPosition)
      })
      require(audits.countDocuments() == 2 && audits.find(originalAuditKey).first() == originalAudit,
        "Resuming changed the original audit or did not store exactly one new audit")
      val resumedAudit = audits.find(new Document("_id", resumed("event_id").str)).first()
      verifyAppliedAudit(resumedAudit, resumedPosition)
      val resumedStored = repo.get(main("id").str).get
      require(repo.db.getCollection("scholarships").countDocuments() == 1 &&
        resumedStored("last_event_id") == resumed("event_id") && resumedStored("added_at") == addedAt,
        "Resuming did not update the original scholarship exactly once")
      val afterWindow = windows.find(windowKey).first()
      require(afterWindow != null && afterWindow.getLong("count") == 3L, "Resuming did not preserve the old window count")
      val checkpoint = config.root.toAbsolutePath.normalize().relativize(Streaming.checkpointPath(config)).toString.replace('\\', '/')
      val restartProof = ujson.Obj("checkpoint" -> checkpoint,
        "previous_spark_app_id" -> originalContext.applicationId, "resumed_spark_app_id" -> spark.sparkContext.applicationId,
        "queries" -> offsetProof, "new_audit_id" -> resumed("event_id").str, "unique_audits_before" -> 1,
        "unique_audits_after" -> 2, "window_start" -> startText, "window_count_before" -> 2, "window_count_after" -> 3)

      publish(kafka, config.kafkaTopic, second); phase()
      val secondStored = repo.get(main("id").str).get
      require(secondStored("title") == updated("title"), "Updated title was not applied")
      require(secondStored("added_at") == addedAt, "An update changed immutable addition time")
      publish(kafka, config.kafkaTopic, late); phase()
      require(repo.get(lateRecord("id").str).nonEmpty, "Late event was lost from catalogue")
      require(repo.db.getCollection("scholarships").countDocuments() == 2, "Unexpected catalogue count")
      require(repo.db.getCollection("ingest_events").countDocuments() == 4, "Unexpected unique event count")
      val dropped = progress.iterator.flatMap(_.obj.get("stateOperators").toSeq.flatMap(_.arr))
        .map(_.obj.get("numRowsDroppedByWatermark").map(_.num.toLong).getOrElse(0L)).sum
      require(dropped >= 1, "Late observation must be dropped from stateful metrics, while retained in catalogue")
      require(repo.db.getCollection("stream_windows").countDocuments() >= 1, "No real stateful window was written")
      spark.stop()
      val insights = Batch.run(config).obj
      val snapshotRun = insights("snapshot_run_id").str
      require(insights("total_listings").num == 2, "Spark SQL aggregate count disagrees")
      require(repo.insightRecords(ujson.Obj(), snapshotRun).size == 2, "SQL source snapshot is incomplete")
      val before = repo.insightRecords(ujson.Obj("id" -> main("id")), snapshotRun).head("title")
      val later = cloneRecord(updated)
      later("title") = "Explicit Scala replay scenario: after snapshot"
      repo.applyEvent(Events.make(later, base.plusSeconds(2400), "updated", "replay", Some(token)))
      require(repo.insightRecords(ujson.Obj("id" -> main("id")), snapshotRun).head("title") == before,
        "Personalized SQL source run changed with live catalogue")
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
      val latency = measureLatency(config, repo, kafka, main, token)
      val report = ujson.Obj("status" -> "passed", "mode" -> "explicit_scala_replay_integration_scenario", "run_id" -> token,
        "database" -> config.mongoDatabase, "topic" -> config.kafkaTopic, "spark_version" -> "4.0.3",
        "producer_to_storage_seconds" -> firstLatency, "observation_to_confirmed_storage" -> latency,
        "restart" -> restartProof, "catalogue_records" -> 2, "streamed_unique_events_before_snapshot" -> 4,
        "invalid_records" -> 2, "rows_dropped_by_watermark" -> ujson.Num(dropped.toDouble), "snapshot_run_id" -> snapshotRun,
        "checks" -> ujson.Arr("real Kafka input", "duplicate idempotency", "invalid JSON and schema quarantine", "update ordering",
          "immutable added_at", "late catalogue preservation", "late metric exclusion", "real Mongo sink", "Spark SQL Mongo read",
          "immutable personalized source snapshot", "deterministic replay retry", "replay run hash/rate verification", "runtime heartbeat",
          "Kafka offsets and query identity restored after Spark restart", "window count preserved after Spark restart",
          "observation-to-confirmed-storage latency measured for 30 events"),
        "completed_at" -> Instant.now().toString)
      val output = config.root.resolve(s".runtime/scenarios/scala-$token/report.json")
      Files.writeString(output, report.render(indent = 2), StandardCharsets.UTF_8)
      report
    } finally { kafka.close(); spark.stop(); repo.close() }
  }
}
