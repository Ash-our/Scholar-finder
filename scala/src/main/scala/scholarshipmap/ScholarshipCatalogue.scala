package scholarshipmap

import java.util.Date
import org.apache.spark.sql.Row
import org.bson.Document
import scala.util.{Failure, Success}

private[scholarshipmap] object ScholarshipCatalogue {
  def write(rows: Iterator[Row], repo: MongoRepository, batchId: Long): Unit = {
    rows.foreach { row =>
      val raw = Option(row.getAs[String]("raw")).getOrElse("")
      val topic = row.getAs[String]("topic")
      val partition = row.getAs[Int]("partition")
      val offset = row.getAs[Long]("offset")

      Streaming.decode(raw, topic, repo.db.getName) match {
        case Failure(error) =>
          val invalid = new Document("raw", raw.take(10000))
            .append("error", Option(error.getMessage).getOrElse(error.toString).take(1000))
            .append("batch_id", Long.box(batchId)).append("recorded_at", new Date())
          Streaming.upsert(repo, "invalid_events", s"$topic:$partition:$offset", invalid, insertOnly = true)
        case Success(event) =>
          val award = event("scholarship")
          val title = award("title").str.replaceAll("^ +| +$", "")
          if (title.nonEmpty) award("title") = title
          repo.applyEvent(event, ujson.Obj("topic" -> topic, "partition" -> partition, "offset" -> ujson.Num(offset.toDouble)))
      }
    }
    val status = new Document("last_processed_at", new Date()).append("batch_id", Long.box(batchId))
      .append("engine", Streaming.Engine)
    Streaming.upsert(repo, "pipeline_status", "ingestion", status)
  }
}
