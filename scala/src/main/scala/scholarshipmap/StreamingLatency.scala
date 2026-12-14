package scholarshipmap

import java.time.Instant
import java.util.concurrent.TimeUnit
import org.apache.kafka.clients.producer.{KafkaProducer, RecordMetadata}
import org.bson.Document
import scala.collection.mutable
import scala.jdk.CollectionConverters._

/** The timing experiment uses its own demo data, Kafka topic and Spark checkpoint. */
private[scholarshipmap] object StreamingLatency {
  // Keep the statistics calculation independent of Kafka, MongoDB and the number of probes.
  def percentiles(seconds: Seq[Double]): (Double, Double) = {
    require(seconds.nonEmpty, "Expected at least one observation")
    val sorted = seconds.sorted
    val n = sorted.size
    ((sorted((n - 1) / 2) + sorted(n / 2)) / 2, sorted(math.ceil(0.95 * n).toInt - 1))
  }

  private case class LatencyProbe(eventId: String, observedAt: Instant, startedAt: Long, position: RecordMetadata)

  def measure(config: Settings, repo: MongoRepository, kafka: KafkaProducer[String, String],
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
      LatencyProbe(event("event_id").str, observedAt, startedAt, StreamingScenario.publish(kafka, config.kafkaTopic, event))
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
            StreamingScenario.verifyAppliedAudit(audit, probe.position)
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
      val (median, p95) = percentiles(samples.map(_("seconds").num))
      ujson.Obj("sample_count" -> samples.size, "median_seconds" -> median, "p95_seconds" -> p95,
        "topic" -> config.kafkaTopic, "database" -> config.mongoDatabase,
        "p95_method" -> "nearest rank", "poll_interval_ms" -> ujson.Num(intervalMs.toDouble),
        "measurement" -> "Elapsed time from event observation to first MongoDB read confirming an applied audit after catalogue writes",
        "samples" -> ujson.Arr.from(samples))
    } finally {
      try spark.streams.active.foreach(_.stop())
      finally spark.stop()
    }
  }
}
