package scholarshipmap

import com.mongodb.client.model.UpdateOptions
import java.sql.Timestamp
import java.time.Instant
import java.util.Date
import org.apache.spark.sql.{DataFrame, Encoders, Row}
import org.apache.spark.sql.functions._
import org.bson.Document

/** Window path. Count valid Kafka deliveries, including repeated event IDs. */
private[scholarshipmap] object ObservationWindows {
  val Width = "5 minutes"
  val Delay = "10 minutes" // Allow two reporting intervals of out-of-order event time.
  private val TimeFormat = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"

  case class Observation(source_id: String, event_type: String, observed_at: Timestamp)

  def aggregate(raw: DataFrame, database: String): DataFrame = {
    val observations = raw.select("raw", "topic").flatMap { row: Row =>
      Streaming.decode(row.getString(0), row.getString(1), database).toOption.map { event =>
        Observation(event("source_id").str, event("event_type").str, Timestamp.from(Domain.instant(event("observed_at"))))
      }
    }(Encoders.product[Observation])

    observations.withWatermark("observed_at", Delay)
      .groupBy(window(col("observed_at"), Width), col("source_id"), col("event_type")).count()
      .select(col("source_id"), col("event_type"), col("count"),
        date_format(col("window.start"), TimeFormat).alias("window_start"),
        date_format(col("window.end"), TimeFormat).alias("window_end"))
  }

  def key(source: String, eventType: String, start: String): String =
    SparkRuntime.sha256(s"$source|$eventType|$start")

  // Update mode emits the new total. Replacing it makes a retried write safe.
  def write(rows: Iterator[Row], repo: MongoRepository, batchId: Long): Unit = {
    val windows = repo.db.getCollection("stream_windows")
    val upsert = new UpdateOptions().upsert(true)
    rows.foreach { row =>
      val source = row.getAs[String]("source_id")
      val kind = row.getAs[String]("event_type")
      val start = row.getAs[String]("window_start")
      val values = new Document("source_id", source).append("event_type", kind)
        .append("window_start", start).append("window_end", row.getAs[String]("window_end"))
        .append("count", Long.box(row.getAs[Long]("count"))).append("updated_at", Date.from(Instant.now()))
        .append("batch_id", Long.box(batchId)).append("measure", "observations")
        .append("watermark", Delay).append("window", Width)
      windows.updateOne(new Document("_id", key(source, kind, start)), new Document("$set", values), upsert)
    }
  }
}
