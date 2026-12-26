package scholarshipmap

import java.sql.Timestamp
import java.util.Date
import org.apache.spark.sql.{DataFrame, Dataset, Encoders, Row}
import org.apache.spark.sql.functions._
import org.bson.Document
import scala.jdk.CollectionConverters._

private[scholarshipmap] object ObservationWindows {
  val Width = "5 minutes"
  val Delay = "10 minutes"
  private val TimeFormat = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"

  case class Observation(source_id: String, event_type: String, observed_at: Timestamp)

  def aggregate(raw: DataFrame, database: String): DataFrame = {
    val observations = raw.select("raw", "topic").flatMap { row: Row =>
      Streaming.decode(row.getString(0), row.getString(1), database).toOption.map { event =>
        Observation(event("source_id").str, event("event_type").str, Timestamp.from(Domain.instant(event("observed_at"))))
      }
    }(Encoders.product[Observation])

    counts(observations, Delay)
  }

  def counts(observations: Dataset[Observation], delay: String): DataFrame = {
    observations.withWatermark("observed_at", delay)
      .groupBy(window(col("observed_at"), Width), col("source_id"), col("event_type")).count()
      .select(col("source_id"), col("event_type"), col("count"),
        date_format(col("window.start"), TimeFormat).alias("window_start"),
        date_format(col("window.end"), TimeFormat).alias("window_end"))
  }

  def key(source: String, eventType: String, start: String): String =
    SparkRuntime.sha256(s"$source|$eventType|$start")

  // Update mode emits the new total. Replacing it makes a retried write safe.
  def write(rows: Iterator[Row], repo: MongoRepository, batchId: Long): Unit = {
    rows.foreach { row =>
      val fields = row.getValuesMap[AnyRef](row.schema.fieldNames.toIndexedSeq)
      val values = new Document(fields.asJava).append("updated_at", new Date())
        .append("batch_id", Long.box(batchId)).append("measure", "observations")
        .append("watermark", Delay).append("window", Width)
      val id = key(values.getString("source_id"), values.getString("event_type"), values.getString("window_start"))
      Streaming.upsert(repo, "stream_windows", id, values)
    }
  }
}
