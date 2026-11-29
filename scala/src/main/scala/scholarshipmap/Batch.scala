package scholarshipmap

import java.time.Instant
import java.util.{Date, UUID}
import com.mongodb.client.model.{ReplaceOptions, UpdateOptions}
import org.bson.Document
import org.apache.spark.sql.{DataFrame, Row}
import org.apache.spark.sql.functions._

/** SQL and personalized analytics share one immutable, materialized source run. */
object Batch {
  val queries: Seq[(String, String)] = Seq(
    "by_country" -> "SELECT country, COUNT(DISTINCT id) AS opportunities FROM scholarships LATERAL VIEW EXPLODE(countries) c AS country GROUP BY country ORDER BY opportunities DESC, country",
    "by_degree" -> "SELECT degree, COUNT(DISTINCT id) AS opportunities FROM scholarships LATERAL VIEW EXPLODE(degrees) d AS degree GROUP BY degree ORDER BY opportunities DESC, degree",
    "by_funding" -> "SELECT funding, COUNT(DISTINCT id) AS opportunities FROM scholarships GROUP BY funding ORDER BY opportunities DESC, funding",
    "by_status" -> "SELECT application_state AS status, COUNT(*) AS listings FROM scholarships GROUP BY application_state ORDER BY listings DESC, status",
    "source_completeness" -> "SELECT source_id, COUNT(*) AS listings, SUM(CASE WHEN SIZE(countries) > 0 THEN 1 ELSE 0 END) AS known_destination, SUM(CASE WHEN SIZE(degrees) > 0 THEN 1 ELSE 0 END) AS known_degree, SUM(CASE WHEN SIZE(fields) > 0 THEN 1 ELSE 0 END) AS known_field, SUM(CASE WHEN deadline IS NOT NULL THEN 1 ELSE 0 END) AS dated_deadline, SUM(CASE WHEN official_url IS NOT NULL THEN 1 ELSE 0 END) AS official_link FROM scholarships GROUP BY source_id ORDER BY source_id",
    "upcoming_deadlines" -> "SELECT id, COALESCE(title_ar, title) AS title, deadline FROM scholarships WHERE application_state = 'open' AND deadline IS NOT NULL ORDER BY CAST(deadline AS TIMESTAMP), id LIMIT 12"
  )

  private def savePairs(rows: Iterator[Row], uri: String, database: String, runId: String): Unit = {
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

  private def saveSnapshot(rows: Iterator[Row], uri: String, database: String, runId: String): Unit = {
    val repo = SparkRuntime.repository(uri, database)
    try rows.foreach { row =>
      val record = Domain.scholarship(ujson.read(row.getAs[String]("payload")))
      val key = s"$runId:${record("id").str}"
      val doc = MongoRepository.toDocument(record).append("_id", key).append("_snapshot_run_id", runId)
      repo.db.getCollection("insight_catalogue").replaceOne(new Document("_id", key), doc, new ReplaceOptions().upsert(true))
    } finally repo.close()
  }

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
      states.createOrReplaceTempView("scholarships")
      val insights = ujson.Obj.from(queries.map { case (name, sql) =>
        name -> ujson.Arr.from(spark.sql(sql).toJSON.collect().map(ujson.read(_)))
      })
      val counts = spark.sql("SELECT COUNT(*) AS total, SUM(CASE WHEN identity_resolved THEN 1 ELSE 0 END) AS confirmed FROM scholarships").first()
      insights("computed_at") = clock.toString
      insights("engine") = "Apache Spark SQL 4.0.3 + MongoDB Connector 11.1.0 (Scala)"
      insights("total_listings") = ujson.Num(total.toDouble)
      insights("confirmed_opportunities") = ujson.Num(if (counts.isNullAt(1)) 0.0 else counts.getLong(1).toDouble)
      insights("scope") = "all_collected_listings_not_all_world_scholarships"
      insights("sql_queries") = ujson.Obj.from(queries.map { case (k, v) => k -> ujson.Str(v) })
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
        "candidate_pairs" -> ujson.Num(pairCount.toDouble), "snapshot_run_id" -> runId).render())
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
