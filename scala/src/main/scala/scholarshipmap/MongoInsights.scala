package scholarshipmap

import java.time.Instant
import java.util.Date
import com.mongodb.client.model.{ReplaceOptions, UpdateOptions}
import org.bson.Document
import org.apache.spark.sql.Row
import scala.jdk.CollectionConverters._
import scala.util.Using

private[scholarshipmap] object MongoInsights {
  def savePairs(rows: Iterator[Row], uri: String, database: String, runId: String): Unit = {
    val repo = SparkRuntime.repository(uri, database)
    try rows.foreach { row =>
      def record(prefix: String): ujson.Obj = ujson.Obj(
        "title" -> Option(row.getAs[String](prefix + "_title")).map(ujson.Str(_)).getOrElse(ujson.Null),
        "cycle" -> Option(row.getAs[String](prefix + "_cycle")).map(ujson.Str(_)).getOrElse(ujson.Null),
        "official_url" -> Option(row.getAs[String](prefix + "_url")).map(ujson.Str(_)).getOrElse(ujson.Null))
      val left = row.getAs[String]("left_id")
      val right = row.getAs[String]("right_id")
      val values = new Document("left_id", left).append("right_id", right)
        .append("jaccard", Double.box(row.getAs[Double]("jaccard")))
        .append("identity_evidence_matches", Boolean.box(Similarity.safeToMerge(record("left"), record("right"))))
        .append("run_id", runId).append("computed_at", Date.from(Instant.now()))
        .append("action", "candidate_only_no_automatic_merge")
      repo.db.getCollection("near_duplicate_candidates").updateOne(new Document("_id", SparkRuntime.sha256(s"$left:$right")),
        new Document("$set", values), new UpdateOptions().upsert(true))
    } finally repo.close()
  }

  def saveCrossSource(rows: Iterator[CrossSource.Pair], uri: String, database: String, runId: String): Unit = {
    if (rows.hasNext) Using.resource(SparkRuntime.repository(uri, database)) { repo =>
      val collection = repo.db.getCollection("cross_source_candidates")
      rows.foreach { pair =>
        val key = SparkRuntime.sha256(ujson.Arr(runId, pair.left_id, pair.right_id).render())
        val doc = new Document("_id", key).append("run_id", runId)
          .append("left_id", pair.left_id).append("right_id", pair.right_id)
          .append("left_source", pair.left_source).append("right_source", pair.right_source)
          .append("left_title", pair.left_title).append("right_title", pair.right_title)
          .append("reason", pair.reason).append("cycle", pair.cycle).append("deadline", pair.deadline)
          .append("action", "candidate_only_no_automatic_merge")
        collection.replaceOne(new Document("_id", key), doc, new ReplaceOptions().upsert(true))
      }
    }
  }

  def crossSourceReview(repo: MongoRepository, runId: String): ujson.Obj = {
    val collection = repo.db.getCollection("cross_source_candidates")
    val filter = new Document("run_id", runId)
    // Show conflicting days first. Keep the API payload bounded independently of catalogue size.
    val order = new Document("deadline", 1).append("left_id", 1).append("right_id", 1)
    val rows = collection.find(filter).sort(order).projection(new Document("_id", 0).append("run_id", 0)).limit(20)
    val examples = Using.resource(rows.iterator())(it => ujson.Arr.from(it.asScala.map(MongoRepository.fromDocument)))
    ujson.Obj("scope" -> "full_snapshot", "pairs" -> ujson.Num(collection.countDocuments(filter).toDouble),
      "examples" -> examples)
  }

  def saveSnapshot(rows: Iterator[Row], uri: String, database: String, runId: String): Unit = {
    val repo = SparkRuntime.repository(uri, database)
    try rows.foreach { row =>
      val record = Domain.scholarship(ujson.read(row.getAs[String]("payload")))
      val key = s"$runId:${record("id").str}"
      val doc = MongoRepository.toDocument(record).append("_id", key).append("_snapshot_run_id", runId)
      repo.db.getCollection("insight_catalogue").replaceOne(new Document("_id", key), doc, new ReplaceOptions().upsert(true))
    } finally repo.close()
  }
}
