package scholarshipmap

import com.mongodb.client.model.UpdateOptions
import java.time.Instant
import java.util.Date
import org.apache.spark.sql.Row
import org.bson.Document
import scala.util.{Failure, Success}

/** Catalogue path. Every valid observation is eligible, even after its analytics window closes. */
private[scholarshipmap] object ScholarshipCatalogue {
  private val upsert = new UpdateOptions().upsert(true)

  def write(rows: Iterator[Row], repo: MongoRepository, batchId: Long): Unit = {
    rows.foreach { row =>
      val raw = Option(row.getAs[String]("raw")).getOrElse("")
      val topic = row.getAs[String]("topic")
      val partition = row.getAs[Int]("partition")
      val offset = row.getAs[Long]("offset")

      // Only decoding failures go to quarantine. A failed database write must fail the batch.
      Streaming.decode(raw, topic, repo.db.getName) match {
        case Failure(error) =>
          val invalid = new Document("raw", raw.take(10000))
            .append("error", Option(error.getMessage).getOrElse(error.toString).take(1000))
            .append("batch_id", Long.box(batchId)).append("recorded_at", Date.from(Instant.now()))
          repo.db.getCollection("invalid_events").updateOne(new Document("_id", s"$topic:$partition:$offset"),
            new Document("$setOnInsert", invalid), upsert)
        case Success(event) =>
          val award = event("scholarship")
          val title = award("title").str.replaceAll("^ +| +$", "")
          if (title.nonEmpty) award("title") = title
          repo.applyEvent(event, ujson.Obj("topic" -> topic, "partition" -> partition, "offset" -> ujson.Num(offset.toDouble)))
      }
    }
    repo.db.getCollection("pipeline_status").updateOne(new Document("_id", "ingestion"),
      new Document("$set", new Document("last_processed_at", Date.from(Instant.now()))
        .append("batch_id", Long.box(batchId)).append("engine", "Spark Structured Streaming")), upsert)
  }
}
