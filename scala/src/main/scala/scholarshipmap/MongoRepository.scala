package scholarshipmap

import com.mongodb.{ConnectionString, ErrorCategory, MongoClientSettings, MongoWriteException}
import com.mongodb.client.{MongoClients, MongoCollection, MongoDatabase}
import com.mongodb.client.model.UpdateOptions
import java.time.{Duration, Instant}
import java.util.Date
import java.util.concurrent.TimeUnit
import org.bson.Document
import org.bson.types.{Decimal128, ObjectId}
import scala.jdk.CollectionConverters._
import scala.util.Try
import ujson.{Arr, Bool, Null, Num, Obj, Str, Value}

object MongoRepository {
  final case class ActivityCursor(processedAt: Instant, eventId: String)

  // Source observation/evidence dates retain their public JSON representation;
  // timestamps owned by the store, scheduler and stream are real BSON dates.
  private val sourceDates = Set("fetched_at", "source_checked_at", "official_verified_at", "opens_at")
  private def isDateField(field: String): Boolean = field.endsWith("_at") && !sourceDates(field)

  private def toBson(value: Value, field: String = ""): AnyRef = value match {
    case obj: Obj =>
      val document = new Document()
      obj.obj.foreach { case (key, item) => document.put(key, toBson(item, if (key.startsWith("$")) field else key)) }
      document
    case arr: Arr => arr.value.map(value => toBson(value, field)).asJava
    case Str(text) if isDateField(field) => Date.from(Domain.instant(Str(text)))
    case Str(text) => text
    case Num(number) => java.lang.Double.valueOf(number)
    case Bool(flag) => java.lang.Boolean.valueOf(flag)
    case Null => null
  }
  private def fromBson(value: Any): Value = value match {
    case null => Null
    case doc: Document => Obj.from(doc.asScala.iterator.map { case (key, item) => key -> fromBson(item) })
    case map: java.util.Map[_, _] => Obj.from(map.asScala.iterator.map { case (key, item) => key.toString -> fromBson(item) })
    case list: java.lang.Iterable[_] => Arr.from(list.asScala.iterator.map(fromBson))
    case date: Date => Str(date.toInstant.toString)
    case instant: Instant => Str(instant.toString)
    case flag: java.lang.Boolean => Bool(flag.booleanValue)
    case decimal: Decimal128 => Num(decimal.doubleValue)
    case number: java.lang.Number => Num(number.doubleValue)
    case id: ObjectId => Str(id.toHexString)
    case text: String => Str(text)
    case other => Str(other.toString)
  }
  def toDocument(value: Value): Document = value match {
    case obj: Obj => toBson(obj).asInstanceOf[Document]
    case _ => throw new IllegalArgumentException("A BSON document must be an object")
  }
  def fromDocument(doc: Document): Obj = fromBson(doc).obj match { case fields => Obj.from(fields) }
}

/** Mongo is the durable store. Write the audit marker only after both data writes. */
class MongoRepository(config: Settings) extends AutoCloseable {
  import MongoRepository._
  private val client = MongoClients.create(MongoClientSettings.builder()
    .applyConnectionString(new ConnectionString(config.mongoUri))
    .applyToClusterSettings(settings => settings.serverSelectionTimeout(2500, TimeUnit.MILLISECONDS))
    .applyToSocketSettings(settings => settings.connectTimeout(2500, TimeUnit.MILLISECONDS))
    .applyToConnectionPoolSettings(settings => settings.maxSize(15)).build())
  val db: MongoDatabase = client.getDatabase(config.mongoDatabase)
  private val upsert = new UpdateOptions().upsert(true)
  private def collection(name: String): MongoCollection[Document] = db.getCollection(name)
  private def documents(name: String, query: Document = new Document()): Seq[Document] = collection(name).find(query).iterator().asScala.toVector
  private def withoutInternals(doc: Document): Obj = Obj.from(fromDocument(doc).obj.filterNot { case (key, _) => key.startsWith("_") })
  private def withoutId(doc: Document): Obj = Obj.from(fromDocument(doc).obj.filterNot(_._1 == "_id"))
  private def one(name: String, query: Document): Option[Document] = Option(collection(name).find(query).first())
  override def close(): Unit = client.close()

  def ping(): Boolean = client.getDatabase("admin").runCommand(new Document("ping", 1)).get("ok").asInstanceOf[java.lang.Number].doubleValue == 1.0

  def ensureIndexes(): Unit = {
    Seq("countries", "degrees", "added_at").foreach(field => collection("scholarships").createIndex(new Document(field, 1)))
    collection("scholarships").createIndex(new Document("funding", 1).append("deadline", 1))
    Seq("observed_at", "processed_at").foreach(field => collection("ingest_events").createIndex(new Document(field, 1)))
    collection("ingest_events").createIndex(new Document("scholarship_id", 1).append("processed_at", 1))
    collection("ingest_events").createIndex(new Document("mode", 1).append("processed_at", -1).append("_id", -1))
    collection("source_records").createIndex(new Document("source_id", 1).append("source_record_id", 1))
    Seq("countries", "degrees").foreach(field => collection("insight_catalogue").createIndex(new Document("_snapshot_run_id", 1).append(field, 1)))
  }

  def records(query: Obj = Obj()): Seq[Obj] = documents("scholarships", toDocument(query)).map(doc => Domain.scholarship(withoutInternals(doc)))
  def get(key: String): Option[Obj] = one("scholarships", new Document("_id", key)).map(doc => Domain.scholarship(withoutInternals(doc)))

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

  def saveSourceRun(sourceId: String, values: Obj): Unit = {
    val document = toDocument(values); document.put("source_id", sourceId)
    collection("source_runs").updateOne(new Document("_id", sourceId), new Document("$set", document), upsert)
  }
  def sourceStatus(): Seq[Obj] = documents("source_runs").map(withoutId)
  private def recentHeartbeat(doc: Document, seconds: Long): Boolean = Option(doc.get("last_heartbeat_at")).flatMap {
    case date: Date => Some(date.toInstant)
    case text: String => Try(Instant.parse(text)).toOption
    case _ => None
  }.exists(time => Duration.between(time, Instant.now()).compareTo(Duration.ofSeconds(seconds)) < 0)

  def collectionSchedule(): Value = one("pipeline_status", new Document("_id", "collector_schedule")).map { doc =>
    val result = withoutId(doc); result("scheduler_connected") = Bool(recentHeartbeat(doc, 45)); result
  }.getOrElse(Null)
  def insights(): Option[Obj] = one("insights", new Document("_id", "latest")).map(withoutId)
  def insightRecords(query: Obj, runId: String): Seq[Obj] = {
    val filter = toDocument(query); filter.put("_snapshot_run_id", runId)
    documents("insight_catalogue", filter).map(doc => Domain.scholarship(withoutInternals(doc)))
  }
  def streamStatus(): Obj = {
    val windows = collection("stream_windows").find().sort(new Document("window_start", -1)).limit(100).iterator().asScala.toVector.map(withoutId)
    val runtime = one("pipeline_status", new Document("_id", "runtime")).getOrElse(new Document())
    val queries = Option(runtime.get("active_queries")).collect { case list: java.util.List[_] => list.size }.getOrElse(0)
    Obj("windows" -> Arr.from(windows), "runtime" -> withoutId(runtime),
      "processor_connected" -> Bool(recentHeartbeat(runtime, 25) && runtime.getString("status") == "running" && queries >= 2),
      "processed_events" -> Num(collection("ingest_events").countDocuments(new Document("mode", new Document("$in", Seq("live", "replay").asJava))).toDouble),
      "imported_events" -> Num(collection("ingest_events").countDocuments(new Document("mode", "import")).toDouble),
      "invalid_events" -> Num(collection("invalid_events").countDocuments().toDouble))
  }
}
