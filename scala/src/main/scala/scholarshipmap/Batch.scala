package scholarshipmap

import java.time.Instant
import java.util.UUID
import com.mongodb.client.model.ReplaceOptions
import org.bson.Document
import org.apache.spark.sql.{DataFrame, Row}
import org.apache.spark.sql.functions._

/** SQL and personalized analytics share one immutable, materialized source run. */
object Batch {
  import MongoInsights.{savePairs, saveSnapshot}

  val queries: Seq[(String, String)] = SparkSqlInsights.queries

  def run(config: Settings): ujson.Value = {
    val repo = new MongoRepository(config)
    var spark: org.apache.spark.sql.SparkSession = null
    var frame: DataFrame = null
    var states: DataFrame = null
    var candidates: Similarity.Candidates = null
    try {
      if (repo.db.getCollection("scholarships").countDocuments() == 0) {
        val empty = ujson.Obj("batch" -> "waiting_for_catalogue", "records" -> 0)
        println(empty.render()); return empty
      }
      spark = SparkRuntime.session(config, "ScholarshipMapScalaBatch")
      val raw = spark.read.format("mongodb").option("database", config.mongoDatabase).option("collection", "scholarships").load()
      val sourceColumns = raw.columns.filterNot(_.startsWith("_"))
      val runId = UUID.randomUUID().toString.replace("-", "")
      val uri = config.mongoUri
      val database = config.mongoDatabase
      raw.select(to_json(struct(sourceColumns.map(col).toIndexedSeq: _*)).alias("payload"))
        .foreachPartition((rows: Iterator[Row]) => saveSnapshot(rows, uri, database, runId))
      // SQL and LSH read the completed immutable materialization, never live
      // rows. Even a lost Spark cache partition cannot reread a newer catalogue.
      val snapshot = spark.read.format("mongodb").option("database", config.mongoDatabase).option("collection", "insight_catalogue")
        .option("aggregation.pipeline", ujson.Arr(ujson.Obj("$match" -> ujson.Obj("_snapshot_run_id" -> runId))).render()).load()
      val columns = snapshot.columns.filterNot(_.startsWith("_"))
      frame = snapshot.select(columns.map(col).toIndexedSeq: _*).cache()
      val total = frame.count()
      val clock = Instant.now()
      val applicationState = udf((payload: String) => Catalog.applicationState(Domain.scholarship(ujson.read(payload)), clock))
      states = frame.withColumn("application_state", applicationState(to_json(struct(columns.map(col).toIndexedSeq: _*)))).cache()
      val insights = SparkSqlInsights.compute(spark, states, clock, total)
      SparkCrossSource.pairs(frame).foreachPartition(rows => MongoInsights.saveCrossSource(rows, uri, database, runId))
      val review = MongoInsights.crossSourceReview(repo, runId)
      insights("cross_source_review") = review
      candidates = Similarity.candidateFrame(frame)
      val pairCount = candidates.pairs.map(_.count()).getOrElse(0L)
      if (pairCount > 0) candidates.pairs.foreach(_.foreachPartition((rows: Iterator[Row]) => savePairs(rows, uri, database, runId)))
      insights("near_duplicate_pairs") = ujson.Num(pairCount.toDouble)
      insights("lsh_parameters") = candidates.parameters
      insights("lsh_run_id") = runId
      insights("snapshot_run_id") = runId
      // Publish latest only after the complete source snapshot was persisted.
      repo.db.getCollection("insights").replaceOne(new Document("_id", "latest"),
        MongoRepository.toDocument(insights).append("_id", "latest"), new ReplaceOptions().upsert(true))
      // Retain all materialized runs: an API reader may still hold an older
      // source-run id during concurrent batch jobs. Source rows are never pruned.
      println(ujson.Obj("batch" -> "complete", "records" -> ujson.Num(total.toDouble),
        "candidate_pairs" -> ujson.Num(pairCount.toDouble), "cross_source_pairs" -> review("pairs"),
        "snapshot_run_id" -> runId).render())
      insights
    } finally {
      if (candidates != null) candidates.cached.foreach(_.unpersist())
      if (states != null) states.unpersist()
      if (frame != null) frame.unpersist()
      if (spark != null) spark.stop()
      repo.close()
    }
  }
}
