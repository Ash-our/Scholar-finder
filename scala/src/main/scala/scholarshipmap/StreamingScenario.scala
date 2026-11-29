package scholarshipmap

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.apache.kafka.clients.producer.ProducerRecord
import org.bson.Document
import scala.collection.mutable.ArrayBuffer

/** Explicit synthetic integration scenario. Every write uses a fresh retained demo namespace. */
object StreamingScenario {
  def main(args: Array[String]): Unit = println(run(Settings.load()).render(indent = 2))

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
    val base = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
    val first = Events.make(main, base, mode = "replay", runId = Some(token))
    val updated = cloneRecord(main)
    updated("title") = "Explicit Scala replay scenario: updated"
    val second = Events.make(updated, base.plusSeconds(1200), "updated", "replay", Some(token))
    val lateRecord = cloneRecord(main)
    lateRecord("id") = s"scala-scenario-$token-late"
    lateRecord("source_record_id") = s"scala-scenario-$token-late"
    val late = Events.make(lateRecord, base.minusSeconds(1200), mode = "replay", runId = Some(token))
    val kafka = Replay.producer(config)
    val spark = SparkRuntime.session(config, "ScholarshipMapScalaIntegrationScenario")
    val progress = ArrayBuffer.empty[ujson.Value]
    def publish(event: ujson.Obj): Unit = {
      kafka.send(new ProducerRecord[String, String](config.kafkaTopic, event("scholarship")("id").str, event.render())).get(30, TimeUnit.SECONDS)
      ()
    }
    def phase(): Unit = {
      val queries = Streaming.buildQueries(spark, config, availableNow = true)
      try {
        queries.foreach(q => require(q.awaitTermination(180000), s"Query ${q.name} timed out"))
        queries.foreach(q => progress ++= q.recentProgress.map(p => ujson.read(p.json)))
      } finally queries.filter(_.isActive).foreach(_.stop())
    }
    try {
      val measuredStart = System.nanoTime()
      publish(first); publish(first)
      kafka.send(new ProducerRecord[String, String](config.kafkaTopic, "invalid-json", "{malformed-json")).get(30, TimeUnit.SECONDS)
      val mismatch = ujson.read(first.render())
      mismatch("source_id") = "source-mismatch"
      kafka.send(new ProducerRecord[String, String](config.kafkaTopic, "invalid-schema", mismatch.render())).get(30, TimeUnit.SECONDS)
      phase()
      require(repo.db.getCollection("scholarships").countDocuments() == 1, "Duplicate delivery changed catalogue cardinality")
      require(repo.db.getCollection("ingest_events").countDocuments() == 1, "Duplicate delivery changed unique event count")
      require(repo.db.getCollection("invalid_events").countDocuments() == 2, "Invalid JSON/schema was not quarantined")
      val firstLatency = (System.nanoTime() - measuredStart).toDouble / 1e9
      val firstStored = repo.get(main("id").str).get
      val addedAt = firstStored("added_at")
      publish(second); phase()
      val secondStored = repo.get(main("id").str).get
      require(secondStored("title") == updated("title"), "Updated title was not applied")
      require(secondStored("added_at") == addedAt, "An update changed immutable addition time")
      publish(late); phase()
      require(repo.get(lateRecord("id").str).nonEmpty, "Late event was lost from catalogue")
      require(repo.db.getCollection("scholarships").countDocuments() == 2, "Unexpected catalogue count")
      require(repo.db.getCollection("ingest_events").countDocuments() == 3, "Unexpected unique event count")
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
      val report = ujson.Obj("status" -> "passed", "mode" -> "explicit_scala_replay_integration_scenario", "run_id" -> token,
        "database" -> config.mongoDatabase, "topic" -> config.kafkaTopic, "spark_version" -> "4.0.3",
        "producer_to_storage_seconds" -> firstLatency, "catalogue_records" -> 2, "streamed_unique_events_before_snapshot" -> 3,
        "invalid_records" -> 2, "rows_dropped_by_watermark" -> ujson.Num(dropped.toDouble), "snapshot_run_id" -> snapshotRun,
        "checks" -> ujson.Arr("real Kafka input", "duplicate idempotency", "invalid JSON and schema quarantine", "update ordering",
          "immutable added_at", "late catalogue preservation", "late metric exclusion", "real Mongo sink", "Spark SQL Mongo read",
          "immutable personalized source snapshot", "deterministic replay retry", "replay run hash/rate verification", "runtime heartbeat"),
        "completed_at" -> Instant.now().toString)
      val output = config.root.resolve(s".runtime/scenarios/scala-$token/report.json")
      Files.writeString(output, report.render(indent = 2), StandardCharsets.UTF_8)
      report
    } finally { kafka.close(); spark.stop(); repo.close() }
  }
}
