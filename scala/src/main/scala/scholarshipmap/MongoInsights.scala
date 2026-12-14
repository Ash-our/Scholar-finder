package scholarshipmap

import java.time.Instant
import java.util.Date
import com.mongodb.client.model.{ReplaceOptions, UpdateOptions}
import org.bson.Document
import org.apache.spark.sql.Row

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
