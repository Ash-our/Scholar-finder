package scholarshipmap

import java.sql.Timestamp
import java.time.Instant
import org.apache.spark.sql.functions.{col, udf}
import org.apache.spark.sql.{DataFrame, SparkSession}

private[scholarshipmap] object SparkSqlInsights {
  val queries: Seq[(String, String)] = Seq(
    "by_country" -> "SELECT country, COUNT(DISTINCT id) AS opportunities FROM scholarships LATERAL VIEW EXPLODE(countries) c AS country GROUP BY country ORDER BY opportunities DESC, country",
    "by_degree" -> "SELECT degree, COUNT(DISTINCT id) AS opportunities FROM scholarships LATERAL VIEW EXPLODE(degrees) d AS degree GROUP BY degree ORDER BY opportunities DESC, degree",
    "by_funding" -> "SELECT funding, COUNT(DISTINCT id) AS opportunities FROM scholarships GROUP BY funding ORDER BY opportunities DESC, funding",
    "by_status" -> "SELECT application_state AS status, COUNT(*) AS listings FROM scholarships GROUP BY application_state ORDER BY listings DESC, status",
    "source_completeness" -> "SELECT source_id, COUNT(*) AS listings, SUM(CASE WHEN SIZE(countries) > 0 THEN 1 ELSE 0 END) AS known_destination, SUM(CASE WHEN SIZE(degrees) > 0 THEN 1 ELSE 0 END) AS known_degree, SUM(CASE WHEN SIZE(fields) > 0 THEN 1 ELSE 0 END) AS known_field, SUM(CASE WHEN deadline IS NOT NULL THEN 1 ELSE 0 END) AS dated_deadline, SUM(CASE WHEN official_url IS NOT NULL THEN 1 ELSE 0 END) AS official_link FROM scholarships GROUP BY source_id ORDER BY source_id",
    "upcoming_deadlines" -> "SELECT id, COALESCE(title_ar, title) AS title, deadline FROM scholarships WHERE application_state = 'open' AND deadline_at IS NOT NULL ORDER BY deadline_at, id LIMIT 12"
  )

  def compute(spark: SparkSession, states: DataFrame, clock: Instant, total: Long): ujson.Obj = {
    // Spark's timestamp cast rejects valid minute-precision ISO times such as 13:00Z.
    // Sort by the catalogue instant while returning the original source text.
    val deadlineAt = udf((date: String, zone: String) =>
      Option(date).filter(_.nonEmpty).map(d => Timestamp.from(Catalog.deadlineInstant(d, Option(zone)))).orNull)
    states.withColumn("deadline_at", deadlineAt(col("deadline"), col("deadline_timezone")))
      .createOrReplaceTempView("scholarships")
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
    insights
  }
}
