package scholarshipmap

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.{coalesce, col, lit}

private[scholarshipmap] object SparkCrossSource {
  import CrossSource._

  def pairs(frame: DataFrame): RDD[Pair] = {
    val spark = frame.sparkSession
    import spark.implicits._
    def text(name: String) = coalesce(col(name).cast("string"), lit("")).as(name)
    val blocks = frame.select(col("id"), col("source_id"), col("title"), text("provider"),
      text("official_url"), text("cycle"), text("deadline"), col("degrees"))
      .as[Listing].rdd.map(prepare).flatMap(row => row.keys.iterator.map(_ -> row))

    blocks.groupByKey().flatMap { case (key, rows) =>
      val sources = rows.groupBy(_.row.source_id).values.toVector
      for {
        i <- sources.indices.iterator
        j <- (i + 1 until sources.size).iterator
        a <- sources(i).iterator
        b <- sources(j).iterator
        // Assign overlapping URL, provider and host blocks a single deterministic owner.
        if key == (a.keys intersect b.keys).min
        pair <- candidate(a, b)
      } yield pair
    }
  }
}
