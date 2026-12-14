package scholarshipmap

import java.time.{Duration, Instant}
import java.util.Date
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.Try
import ujson.{Arr, Bool, Null, Num, Obj, Value}

private[scholarshipmap] trait MongoPipelineStatus { self: MongoRepository =>
  import MongoRepository.toDocument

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
