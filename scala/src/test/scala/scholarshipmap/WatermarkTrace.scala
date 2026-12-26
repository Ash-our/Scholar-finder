package scholarshipmap

import java.nio.file.{Files, Path, StandardOpenOption}
import java.time.Instant
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.Using
import ujson.{Arr, Obj}

/** Read-only capture from a complete, unpruned local Spark v1 checkpoint and Mongo audits.
  * No payloads, titles or credentials are exported. Fail closed on missing deliveries.
  */
object WatermarkTrace {
  case class Event(source: String, kind: String, at: Long) {
    def end: Long = (at / 300000 + 1) * 300000
    def group: (String, String, Long) = (source, kind, end)
    def json: Arr = Arr(source, kind, at.toDouble)
  }
  case class Batch(watermark: Long, next: Long, offsets: Vector[Int], events: Vector[Event]) {
    def json: Obj = Obj("watermark_ms" -> watermark.toDouble, "next_ms" -> next.toDouble,
      "end_offsets" -> Arr.from(offsets), "events" -> Arr.from(events.map(_.json)))
  }

  def validate(batches: Seq[Batch]): Unit = {
    require(batches.nonEmpty && batches.head.offsets.nonEmpty)
    var previous = Vector.fill(batches.head.offsets.length)(0)
    var watermark = 0L
    batches.foreach { b =>
      require(b.offsets.length == previous.length && b.offsets.zip(previous).forall { case (a, p) => a >= p })
      require(b.events.size == b.offsets.sum - previous.sum, "Missing or extra observations")
      require(b.watermark == watermark, "Watermark discontinuity")
      b.events.foreach(e => watermark = math.max(watermark, e.at - 600000))
      require(b.next == watermark, "Recorded watermark differs from max event time minus ten minutes")
      previous = b.offsets
    }
  }

  def load(path: Path): Vector[Batch] = {
    val batches = Files.readAllLines(path).asScala.map { line =>
      val b = ujson.read(line)
      val events = b("events").arr.map(e => Event(e(0).str, e(1).str, e(2).num.toLong)).toVector
      Batch(b("watermark_ms").num.toLong, b("next_ms").num.toLong, b("end_offsets").arr.map(_.num.toInt).toVector, events)
    }.toVector
    validate(batches)
    batches
  }

  def main(args: Array[String]): Unit = {
    require(args.length == 1, "Expected a new trace file")
    val config = Settings.load()
    val root = Streaming.checkpointPath(config).resolve("windows")
    def log(name: String, batch: Int) = {
      val lines = Files.readAllLines(root.resolve(s"$name/$batch")).asScala
      require(lines.head == "v1" && lines.size == (if (name == "offsets") 3 else 2))
      lines.tail.map(line => ujson.read(line))
    }
    def commits = Using.resource(Files.list(root.resolve("commits"))) { files =>
      files.iterator.asScala.map(_.getFileName.toString).filter(_.matches("[0-9]+")).map(_.toInt).toVector.sorted
    }
    val ids = commits
    require(ids.nonEmpty && ids == (0 to ids.last).toVector, "Need all committed batches from batch zero")
    Using.resource(new MongoRepository(config)) { repo =>
      val query = new Document("transport.topic", config.kafkaTopic).append("mode", "live")
      val projection = new Document("transport", 1).append("observed_at", 1).append("source_id", 1).append("event_type", 1)
      val audits = repo.db.getCollection("ingest_events").find(query).projection(projection)
      val entries = Using.resource(audits.iterator())(_.asScala.map { a =>
        val t = a.get("transport", classOf[Document])
        val key = t.get("partition", classOf[Number]).intValue -> t.get("offset", classOf[Number]).longValue
        key -> Event(a.getString("source_id"), a.getString("event_type"), a.getDate("observed_at").getTime)
      }.toVector)
      val index = entries.toMap
      require(index.size == entries.size, "Duplicate transport position")
      var start = Vector.empty[Int]
      val batches = ids.map { id =>
        val offsets = log("offsets", id)
        val partitions = offsets(1)(config.kafkaTopic).obj
        val end = Vector.tabulate(partitions.size)(i => partitions(i.toString).num.toInt)
        if (id == 0) start = Vector.fill(end.size)(0)
        val events = end.indices.toVector.flatMap { p =>
          (start(p) until end(p)).map(offset => index(p -> offset.toLong))
        }
        start = end
        Batch(offsets.head("batchWatermarkMs").num.toLong, log("commits", id).head("nextBatchWatermarkMs").num.toLong, end, events)
      }
      validate(batches)
      require(index.size == start.sum, "Audits have advanced beyond this checkpoint")
      val expected = batches.zipWithIndex.flatMap { case (b, i) =>
        val lateCutoff = if (i == 0) 0L else batches(i - 1).watermark
        b.events.filter(_.end > lateCutoff)
      }.groupMapReduce(_.group)(_ => 1L)(_ + _)
      val actual = Using.resource(repo.db.getCollection("stream_windows").find().iterator())(_.asScala.map { doc =>
        require(doc.getString("watermark") == ObservationWindows.Delay && doc.getString("window") == ObservationWindows.Width)
        val end = Instant.parse(doc.getString("window_end")).toEpochMilli
        (doc.getString("source_id"), doc.getString("event_type"), end) -> doc.getLong("count").longValue
      }.toVector)
      require(actual.size == expected.size && actual.toMap == expected && commits == ids,
        "Window counts differ or checkpoint advanced during capture")
      Files.writeString(Path.of(args(0)), batches.map(_.json.render()).mkString("", "\n", "\n"), StandardOpenOption.CREATE_NEW)
      println(s"${ids.size} committed batches, ${index.size} positions, ${actual.size} window groups verified")
    }
  }
}
