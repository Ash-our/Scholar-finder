package scholarshipmap

import java.time.Instant
import org.apache.kafka.clients.producer.{KafkaProducer, RecordMetadata}
import org.bson.Document
import scala.collection.mutable
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._
import scala.util.Using

private[scholarshipmap] object StreamingLatency {
  def percentiles(seconds: Seq[Double]): (Double, Double) = {
    require(seconds.nonEmpty, "Expected at least one observation")
    val sorted = seconds.sorted
    val n = sorted.size
    ((sorted((n - 1) / 2) + sorted(n / 2)) / 2, sorted(math.ceil(0.95 * n).toInt - 1))
  }

  private case class Probe(eventId: String, observedAt: Instant, startedAt: Long, position: RecordMetadata) {
    def confirm(audit: Document): ujson.Obj = {
      val confirmedAt = Instant.now()
      val seconds = (System.nanoTime() - startedAt).toDouble / 1e9
      StreamingScenario.verifyAppliedAudit(audit, position)
      ujson.Obj("event_id" -> eventId, "observed_at" -> observedAt.toString,
        "confirmed_at" -> confirmedAt.toString, "seconds" -> seconds)
    }
  }

  def measure(config: Settings, repo: MongoRepository, kafka: KafkaProducer[String, String],
              template: ujson.Obj, token: String): ujson.Obj = {
    val audits = repo.db.getCollection("ingest_events")
    val catalogue = repo.db.getCollection("scholarships")
    val intervalMs = 25
    def send(index: Int): Probe = {
      val record = ujson.Obj.from(template.obj.toSeq)
      val id = s"scala-scenario-$token-latency-$index"
      record("id") = id
      record("source_record_id") = id
      val observedAt = Instant.now()
      val startedAt = System.nanoTime()
      val event = Events.make(record, observedAt, mode = "replay", runId = Some(s"latency-$token"))
      Probe(event("event_id").str, observedAt, startedAt, StreamingScenario.publish(kafka, config.kafkaTopic, event))
    }

    Using.resource(SparkRuntime.session(config, "ScholarshipMapScalaLatencyScenario")) { spark =>
      val queries = Streaming.buildQueries(spark, config)
      def wave(indices: Seq[Int]): Seq[ujson.Obj] = {
        val probes = indices.map(send)
        val confirmed = mutable.Map.empty[String, ujson.Obj]
        val pending = mutable.Map.from(probes.map(p => p.eventId -> p))
        val deadline = 90.seconds.fromNow
        while (pending.nonEmpty && deadline.hasTimeLeft()) {
          queries.foreach(_.exception.foreach(error => throw error))
          val filter = new Document("_id", new Document("$in", pending.keys.toVector.asJava))
          Using.resource(audits.find(filter).iterator()) { cursor =>
            cursor.asScala.foreach { audit =>
              val id = audit.getString("_id")
              confirmed(id) = pending.remove(id).get.confirm(audit)
            }
          }
          if (pending.nonEmpty) Thread.sleep(intervalMs)
        }
        require(pending.isEmpty, s"Timed out confirming ${pending.size} latency probes in MongoDB")
        val eventIds = new Document("$in", probes.map(_.eventId).asJava)
        require(catalogue.countDocuments(new Document("last_event_id", eventIds)) == probes.size,
          "A latency probe's audit did not correspond to a saved catalogue row")
        probes.map(p => confirmed(p.eventId))
      }

      try {
        wave(0 to 0) // Exclude the warm-up.
        val samples = (1 to 30).grouped(10).flatMap(wave).toVector
        val (median, p95) = percentiles(samples.map(_("seconds").num))
        ujson.Obj("sample_count" -> samples.size, "median_seconds" -> median, "p95_seconds" -> p95,
          "topic" -> config.kafkaTopic, "database" -> config.mongoDatabase,
          "p95_method" -> "nearest rank", "poll_interval_ms" -> intervalMs,
          "measurement" -> "Elapsed time from event observation to first MongoDB read confirming an applied audit after catalogue writes",
          "samples" -> ujson.Arr.from(samples))
      } finally queries.filter(_.isActive).foreach(_.stop())
    }
  }
}
