package scholarshipmap

import java.nio.file.{Files, Path, StandardOpenOption}
import java.nio.file.attribute.FileTime
import java.time.Instant
import org.apache.spark.sql.{DataFrame, Encoders, SparkSession}
import org.apache.spark.sql.streaming.Trigger
import scala.collection.mutable
import ujson.{Arr, Obj}

/** Replay only event-time fields, preserving the original micro-batches. */
object WatermarkEvaluation {
  import WatermarkTrace.{Batch, Event}
  private val delays = Seq(3, 5, 10, 15)
  private type Groups = Map[(String, String, Long), Long]

  private def control(source: String, time: String) =
    Event(source, "discovered", Instant.parse(s"2026-12-01T${time}Z").toEpochMilli)

  // Repeat the same timestamp in successive batches to expose the difference
  // between the late-event cutoff and the current eviction watermark.
  private val controls = Seq(
    Seq(control("initial", "12:20:00")),
    Seq(control("before_cutoff_advances", "12:09:59.999"), control("advance", "12:20:30")),
    Seq(control("ends_at_cutoff", "12:09:59.999"), control("eight_minutes", "12:12:30"), control("ten_minutes_thirty_seconds", "12:10:00"),
      control("fourteen_minutes", "12:06:30"), control("forty_minutes", "11:40:30"))
  )

  private def metrics(batches: Seq[Batch]): Obj = {
    val observations = batches.flatMap { batch =>
      val frontier = if (batch.watermark == 0) 0L else batch.watermark + 600000L
      batch.events.map(e => e.source -> math.max(0L, frontier - e.at))
    }
    def summary(rows: Seq[(String, Long)]): Obj = {
      val lags = rows.map(_._2).sorted
      def percentile(p: Double) = lags(math.ceil(p * lags.size).toInt - 1).toDouble
      Obj("events" -> rows.size, "behind_prior_max" -> lags.count(_ > 0),
        "p95_ms" -> percentile(0.95), "p99_ms" -> percentile(0.99), "max_ms" -> lags.last.toDouble)
    }
    Obj("overall" -> summary(observations), "by_source" ->
      Obj.from(observations.groupBy(_._1).toSeq.sortBy(_._1).map { case (name, rows) => name -> summary(rows) }))
  }

  private def expected(batches: Seq[Seq[Event]], minutes: Int): Groups = {
    val maxima = batches.scanLeft(0L)((previous, rows) => rows.foldLeft(previous)((m, e) => math.max(m, e.at)))
    // Spark 4.0.3 uses the previous batch's input watermark for late rows.
    batches.zipWithIndex.flatMap { case (rows, i) =>
      val cutoff = math.max(0L, maxima(math.max(0, i - 1)) - minutes * 60000L)
      rows.filter(_.end > cutoff)
    }.groupMapReduce(_.group)(_ => 1L)(_ + _)
  }

  private def replay(spark: SparkSession, dir: Path, batches: Seq[Seq[Event]], synthetic: Boolean): Arr = {
    val input = Files.createDirectories(dir.resolve("inputs"))
    batches.zipWithIndex.foreach { case (events, i) =>
      val lines = events.map(e => Obj("source_id" -> e.source, "event_type" -> e.kind,
        "observed_at" -> Instant.ofEpochMilli(e.at).toString).render())
      // Keep idle batches too. A placeholder is filtered before the watermarked operator.
      val content = if (lines.isEmpty) "{}\n" else lines.mkString("", "\n", "\n")
      val file = Files.writeString(input.resolve(s"$i.json"), content)
      Files.setLastModifiedTime(file, FileTime.fromMillis(1700000000000L + 2000L * i))
    }
    val encoder = Encoders.product[ObservationWindows.Observation]
    val data = spark.readStream.schema(encoder.schema).option("maxFilesPerTrigger", 1)
      .json(input.toString).filter("source_id IS NOT NULL").as(encoder)
    Arr.from(delays.map { minutes =>
      val totals = mutable.Map.empty[(String, String, Long), Long]
      val query = ObservationWindows.counts(data, s"$minutes minutes").writeStream
        .outputMode("update").trigger(Trigger.AvailableNow())
        .option("checkpointLocation", dir.resolve(s"checkpoint-$minutes").toString)
        .foreachBatch { (batch: DataFrame, _: Long) =>
          batch.collect().foreach { row =>
            val end = Instant.parse(row.getAs[String]("window_end")).toEpochMilli
            totals((row.getAs[String]("source_id"), row.getAs[String]("event_type"), end)) = row.getAs[Long]("count")
          }
        }.start()
      try require(query.awaitTermination(300000), "Replay timed out")
      finally if (query.isActive) query.stop()
      val progress = query.recentProgress
      val inputs = progress.filter(_.numInputRows > 0)
      require(inputs.map(_.numInputRows).toSeq == batches.map(rows => math.max(1L, rows.size.toLong)), "Micro-batch boundaries changed")
      inputs.zip(batches).foreach { case (p, events) =>
        if (events.nonEmpty)
          require(Instant.parse(p.eventTime.get("max")).toEpochMilli == events.map(_.at).max, "Batch order changed")
      }
      val states = progress.flatMap(_.stateOperators)
      require(totals.toMap == expected(batches, minutes), "Spark groups disagree with the window-end cutoff")
      // The state operator sees partially aggregated rows. One dropped row
      // can represent many deliveries for the same group in a single file.
      val operatorDrops = states.map(_.numRowsDroppedByWatermark).sum
      val dropped = batches.map(_.size).sum - totals.values.sum
      require(operatorDrops <= dropped && (dropped == 0) == (operatorDrops == 0),
        s"Unexpected operator drops $operatorDrops for $dropped missing observations")
      val result = Obj("minutes" -> minutes, "retained" -> totals.values.sum.toInt, "dropped" -> dropped.toInt,
        "operator_rows_dropped" -> operatorDrops.toInt, "groups_written" -> totals.size,
        "peak_state_rows" -> states.map(_.numRowsTotal).max.toInt)
      if (synthetic) result("accepted") = Arr.from(totals.keys.map(_._1).toSeq.sorted)
      println(result.render())
      result
    })
  }

  def main(args: Array[String]): Unit = {
    require(args.length == 2, "Expected trace and output paths")
    val path = Path.of(args(0))
    val trace = WatermarkTrace.load(path)
    require(trace.size < 100, "Replay must fit Spark's 100 retained progress reports")
    val batches = trace.map(_.events)
    val times = batches.flatten.map(_.at)
    val config = Settings.load().copy(sparkMaster = "local[2]")
    val root = Files.createTempDirectory(Files.createDirectories(config.root.resolve(".runtime/scenarios")), "watermark-")
    val spark = SparkRuntime.session(config, "WatermarkComparison", withConnectors = false)
    try {
      val report = Obj("spark" -> spark.version, "trace_sha256" -> SparkRuntime.sha256(Files.readAllBytes(path)),
        "first_observed_at" -> Instant.ofEpochMilli(times.min).toString, "last_observed_at" -> Instant.ofEpochMilli(times.max).toString,
        "committed_batches" -> trace.size, "nonempty_batches" -> batches.count(_.nonEmpty),
        "width" -> ObservationWindows.Width, "configured_delay" -> ObservationWindows.Delay, "lag" -> metrics(trace))
      report("synthetic_control") = replay(spark, root.resolve("boundary"), controls, synthetic = true)
      report("observed_replay") = replay(spark, root.resolve("measured"), batches, synthetic = false)
      report("completed_at") = Instant.now().toString
      Files.writeString(Path.of(args(1)), report.render(indent = 2) + "\n", StandardOpenOption.CREATE_NEW)
    } finally spark.stop()
  }
}
