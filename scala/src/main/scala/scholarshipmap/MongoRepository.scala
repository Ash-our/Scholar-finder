package scholarshipmap

import com.mongodb.{ConnectionString, MongoClientSettings}
import com.mongodb.client.{MongoClients, MongoCollection, MongoDatabase}
import com.mongodb.client.model.UpdateOptions
import java.time.Instant
import java.util.Date
import java.util.concurrent.TimeUnit
import org.bson.Document
import org.bson.types.{Decimal128, ObjectId}
import scala.jdk.CollectionConverters._
import ujson.{Arr, Bool, Null, Num, Obj, Str, Value}

object MongoRepository {
  final case class ActivityCursor(processedAt: Instant, eventId: String)

  // Source observation/evidence dates retain their public JSON representation;
  // timestamps owned by the store, scheduler and stream are real BSON dates.
  private val sourceDates = Set("fetched_at", "source_checked_at", "official_verified_at", "opens_at")
  private def isDateField(field: String): Boolean = field.endsWith("_at") && !sourceDates(field)

  private[scholarshipmap] def toBson(value: Value, field: String = ""): AnyRef = value match {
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
class MongoRepository(config: Settings) extends AutoCloseable with MongoIngestEvents with MongoPipelineStatus {
  import MongoRepository._
  private val client = MongoClients.create(MongoClientSettings.builder()
    .applyConnectionString(new ConnectionString(config.mongoUri))
    .applyToClusterSettings(settings => settings.serverSelectionTimeout(2500, TimeUnit.MILLISECONDS))
    .applyToSocketSettings(settings => settings.connectTimeout(2500, TimeUnit.MILLISECONDS))
    .applyToConnectionPoolSettings(settings => settings.maxSize(15)).build())
  val db: MongoDatabase = client.getDatabase(config.mongoDatabase)
  protected val upsert = new UpdateOptions().upsert(true)
  protected def collection(name: String): MongoCollection[Document] = db.getCollection(name)
  protected def documents(name: String, query: Document = new Document()): Seq[Document] = collection(name).find(query).iterator().asScala.toVector
  private def withoutInternals(doc: Document): Obj = Obj.from(fromDocument(doc).obj.filterNot { case (key, _) => key.startsWith("_") })
  protected def withoutId(doc: Document): Obj = Obj.from(fromDocument(doc).obj.filterNot(_._1 == "_id"))
  protected def one(name: String, query: Document): Option[Document] = Option(collection(name).find(query).first())
  override def close(): Unit = client.close()

  def ping(): Boolean = client.getDatabase("admin").runCommand(new Document("ping", 1)).get("ok").asInstanceOf[java.lang.Number].doubleValue == 1.0

  def ensureIndexes(): Unit = {
    Seq("countries", "degrees", "added_at").foreach(field => collection("scholarships").createIndex(new Document(field, 1)))
    collection("scholarships").createIndex(new Document("funding", 1).append("deadline", 1))
    Seq("observed_at", "processed_at").foreach(field => collection("ingest_events").createIndex(new Document(field, 1)))
    collection("ingest_events").createIndex(new Document("scholarship_id", 1).append("processed_at", 1))
    collection("ingest_events").createIndex(new Document("mode", 1).append("processed_at", -1).append("_id", -1))
    collection("source_records").createIndex(new Document("source_id", 1).append("source_record_id", 1))
    collection("cross_source_candidates").createIndex(new Document("run_id", 1).append("deadline", 1)
      .append("left_id", 1).append("right_id", 1))
    Seq("countries", "degrees").foreach(field => collection("insight_catalogue").createIndex(new Document("_snapshot_run_id", 1).append(field, 1)))
  }

  def records(query: Obj = Obj()): Seq[Obj] = documents("scholarships", toDocument(query)).map(doc => Domain.scholarship(withoutInternals(doc)))
  def get(key: String): Option[Obj] = one("scholarships", new Document("_id", key)).map(doc => Domain.scholarship(withoutInternals(doc)))

  def insights(): Option[Obj] = one("insights", new Document("_id", "latest")).map(withoutId)
  def insightRecords(query: Obj, runId: String): Seq[Obj] = {
    val filter = toDocument(query); filter.put("_snapshot_run_id", runId)
    documents("insight_catalogue", filter).map(doc => Domain.scholarship(withoutInternals(doc)))
  }
}
