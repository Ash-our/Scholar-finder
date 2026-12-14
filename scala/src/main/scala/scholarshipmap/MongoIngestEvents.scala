package scholarshipmap

import com.mongodb.{ErrorCategory, MongoWriteException}
import java.time.Instant
import java.util.Date
import org.bson.Document
import scala.jdk.CollectionConverters._
import ujson.{Null, Obj, Value}

private[scholarshipmap] trait MongoIngestEvents { self: MongoRepository =>
  import MongoRepository._

  private def newerFilter(key: String, observedAt: Date, eventId: String): Document = new Document("_id", key).append("$or", Seq(
    new Document("_observed_at", new Document("$exists", false)),
    new Document("_observed_at", new Document("$lt", observedAt)),
    new Document("_observed_at", observedAt).append("_event_id", new Document("$lt", eventId))).asJava)

  def applyEvent(value: Obj, transport: Value = Null): String = {
    val event = Domain.event(value)
    val mode = event("mode").str
    if (mode == "replay" && !db.getName.endsWith("_demo")) throw new IllegalArgumentException("Replay requires a separate database ending in _demo")
    val eventId = event("event_id").str
    if (one("ingest_events", new Document("_id", eventId)).nonEmpty) return "duplicate"
    val record = Obj.from(event("scholarship").obj.filterNot { case (key, _) => Domain.storageFields(key) })
    val processedAt = Date.from(Instant.now())
    val prior = one("scholarships", new Document("_id", record("id").str))
    if (prior.exists(doc => Option(doc.get("cycle")).map(_.toString) != (if (record("cycle") == Null) None else Some(record("cycle").str)))) {
      val id = record("id").str
      val cycle = if (record("cycle") == Null || record("cycle").str.isEmpty) "unknown" else record("cycle").str
      val prefix = id.codePoints().limit(125).toArray
      record("id") = new String(prefix, 0, prefix.length) + "-" + Events.sha256(s"$id|$cycle").take(20)
    }
    val observedAt = Date.from(Domain.instant(event("observed_at")))
    val metadata = new Document("_observed_at", observedAt).append("_event_id", eventId).append("_mode", mode)
      .append("_content_hash", event("content_hash").str).append("updated_at", processedAt).append("last_event_id", eventId)
      .append("last_observed_at", observedAt).append("ingestion_mode", mode)
    val sourceKey = s"${event("source_id").str}:${event("source_record_id").str}"
    var applied = false
    Seq("source_records" -> sourceKey, "scholarships" -> record("id").str).foreach { case (name, key) =>
      val changes = toDocument(record); changes.putAll(metadata)
      try {
        val result = collection(name).updateOne(newerFilter(key, observedAt, eventId),
          new Document("$set", changes).append("$setOnInsert", new Document("added_at", processedAt)), upsert)
        applied = result.getModifiedCount > 0 || result.getUpsertedId != null
      } catch {
        case error: MongoWriteException if error.getError.getCategory == ErrorCategory.DUPLICATE_KEY => applied = false
      }
      if (mode == "live" || mode == "replay") {
        collection(name).updateOne(new Document("_id", key).append("first_streamed_at", null), new Document("$set", new Document("first_streamed_at", processedAt)))
        collection(name).updateOne(new Document("_id", key), new Document("$min", new Document("first_streamed_at", processedAt)))
      }
    }
    val audit = new Document("observed_at", observedAt).append("processed_at", processedAt).append("source_id", event("source_id").str)
      .append("event_type", event("event_type").str).append("scholarship_id", record("id").str).append("mode", mode)
      .append("run_id", if (event("run_id") == Null) null else event("run_id").str).append("applied", applied)
      .append("title", if (record("title_ar") != Null && record("title_ar").str.nonEmpty) record("title_ar").str else record("title").str)
      .append("transport", toBson(transport))
    // A crash before this marker leaves retryable, ordered data writes; a marker
    // written first could incorrectly suppress a retry after losing the data.
    collection("ingest_events").updateOne(new Document("_id", eventId), new Document("$setOnInsert", audit), upsert)
    if (applied) "applied" else "stale"
  }

  def backfillTimestamps(): Int = {
    var changed = 0
    documents("scholarships", new Document("added_at", null)).foreach { record =>
      val events = collection("ingest_events").find(new Document("scholarship_id", record.get("_id")).append("processed_at", new Document("$type", "date")))
        .sort(new Document("processed_at", 1)).iterator().asScala.toVector
      if (events.nonEmpty) {
        val applied = events.filter(event => !event.containsKey("applied") || java.lang.Boolean.TRUE == event.get("applied"))
        val latest = events.find(event => event.get("_id") == record.get("_event_id")).getOrElse((if (applied.nonEmpty) applied else events).last)
        val streamed = events.find(event => Set("live", "replay")(Option(event.getString("mode")).getOrElse("")))
        val values = new Document("added_at", events.head.get("processed_at")).append("updated_at", latest.get("processed_at"))
          .append("first_streamed_at", streamed.map(_.get("processed_at")).orNull)
          .append("last_event_id", Option(latest.get("_id")).map(_.toString).orNull).append("last_observed_at", latest.get("observed_at")).append("ingestion_mode", latest.get("mode"))
        val result = collection("scholarships").updateOne(new Document("_id", record.get("_id")).append("added_at", null), new Document("$set", values))
        changed += result.getModifiedCount.toInt
      }
    }
    changed
  }

  def recentEvents(limit: Int = 30, before: Option[ActivityCursor] = None): Seq[Obj] = {
    val query = new Document("mode", new Document("$in", Seq("live", "replay").asJava))
    before.foreach { activity =>
      val processedAt = Date.from(activity.processedAt)
      query.append("$or", Seq(
        new Document("processed_at", new Document("$lt", processedAt)),
        new Document("processed_at", processedAt).append("_id", new Document("$lt", activity.eventId))
      ).asJava)
    }
    val events = collection("ingest_events").find(query).sort(new Document("processed_at", -1).append("_id", -1)).limit(limit).iterator()
    try events.asScala.toVector.map { event =>
      val key = event.getString("scholarship_id")
      val title = Option(event.getString("title")).filter(_.nonEmpty).orElse {
        one("scholarships", new Document("_id", key)).flatMap(doc => Option(doc.getString("title_ar")).filter(_.nonEmpty).orElse(Option(doc.getString("title"))))
      }.getOrElse(key)
      val result = Obj("event_id" -> event.get("_id").toString, "scholarship_id" -> key, "title" -> title)
      val values = fromDocument(event)
      Seq("source_id", "event_type", "observed_at", "processed_at", "mode", "applied", "transport").foreach(key => result(key) = values.obj.getOrElse(key, Null))
      result
    } finally events.close()
  }

  def recordInvalid(raw: String, error: String, batchId: Option[Long] = None): Unit = {
    collection("invalid_events").insertOne(new Document("raw", Option(raw).getOrElse("").take(10000)).append("error", Option(error).getOrElse("").take(1000))
      .append("batch_id", batchId.map(java.lang.Long.valueOf).orNull).append("recorded_at", Date.from(Instant.now())))
  }
}
