package scholarshipmap

import java.nio.file.Paths
import java.time.Instant
import java.util.Date
import java.util.concurrent.{Executors, TimeUnit}
import com.mongodb.client.model.UpdateOptions
import org.bson.Document
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions._
import org.apache.spark.sql.streaming.{StreamingQuery, Trigger}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** Independent ingestion and event-time metrics: a late event still enters the catalogue. */
object Streaming {
  /** SM_CHECKPOINT_DIR remains the base; Python's existing subdirectories are untouched. */
  def checkpointPath(config: Settings): java.nio.file.Path = {
    val namespace = if (config.kafkaTopic.endsWith(".demo") && config.mongoDatabase.endsWith("_demo")) "demo" else "live"
    Paths.get(config.checkpointDir).toAbsolutePath.resolve("scala").resolve(namespace)
  }

  def validEventJson(raw: String): Boolean = try {
    Domain.event(ujson.read(raw)); true
  } catch { case NonFatal(_) => false }

  private def routedEvent(raw: String, topic: String, database: String): ujson.Obj = {
    val event = Domain.event(ujson.read(raw))
    require(event("mode").str != "replay" || (database.endsWith("_demo") && topic.endsWith(".demo")),
      "Replay events require both a .demo topic and a separate database ending in _demo")
    event
  }

  def validEventForRoute(raw: String, topic: String, database: String): Boolean = try {
    routedEvent(raw, topic, database); true
  } catch { case NonFatal(_) => false }

  def windowKey(source: String, eventType: String, start: String): String =
    SparkRuntime.sha256(s"$source|$eventType|$start")

  private def ingestPartition(rows: Iterator[Row], uri: String, database: String, batchId: Long): Unit = {
    val repo = SparkRuntime.repository(uri, database)
    try {
      rows.foreach { row =>
        val raw = Option(row.getAs[String]("raw")).getOrElse("")
        val parsed = try Right(routedEvent(raw, row.getAs[String]("topic"), database)) catch {
          case NonFatal(error) => Left(error)
        }
        parsed match {
          case Left(error) =>
            val key = s"${row.getAs[String]("topic")}:${row.getAs[Int]("partition")}:${row.getAs[Long]("offset")}"
            val invalid = new Document("raw", raw.take(10000)).append("error", Option(error.getMessage).getOrElse(error.toString).take(1000))
              .append("batch_id", Long.box(batchId)).append("recorded_at", Date.from(Instant.now()))
            repo.db.getCollection("invalid_events").updateOne(new Document("_id", key),
              new Document("$setOnInsert", invalid), new UpdateOptions().upsert(true))
          case Right(event) =>
            val title = Option(row.getAs[String]("normalized_title")).getOrElse("")
            if (title.nonEmpty) event("scholarship").obj.update("title", ujson.Str(title))
            // DB/transport failures deliberately escape: Spark retries the batch.
            repo.applyEvent(event, ujson.Obj("topic" -> row.getAs[String]("topic"),
              "partition" -> row.getAs[Int]("partition"), "offset" -> ujson.Num(row.getAs[Long]("offset").toDouble)))
        }
      }
      repo.db.getCollection("pipeline_status").updateOne(new Document("_id", "ingestion"),
        new Document("$set", new Document("last_processed_at", Date.from(Instant.now()))
          .append("batch_id", Long.box(batchId)).append("engine", "Spark Structured Streaming")), new UpdateOptions().upsert(true))
    } finally repo.close()
  }

  private def metricsPartition(rows: Iterator[Row], uri: String, database: String, batchId: Long): Unit = {
    val repo = SparkRuntime.repository(uri, database)
    try rows.foreach { row =>
      val source = row.getAs[String]("source_id")
      val eventType = row.getAs[String]("event_type")
      val start = row.getAs[String]("window_start")
      val values = new Document("source_id", source).append("event_type", eventType)
        .append("window_start", start).append("window_end", row.getAs[String]("window_end"))
        .append("count", Long.box(row.getAs[Long]("count"))).append("updated_at", Date.from(Instant.now()))
        .append("batch_id", Long.box(batchId)).append("measure", "observations")
        .append("watermark", "10 minutes").append("window", "5 minutes")
      repo.db.getCollection("stream_windows").updateOne(new Document("_id", windowKey(source, eventType, start)),
        new Document("$set", values), new UpdateOptions().upsert(true))
    } finally repo.close()
  }

  def buildQueries(spark: SparkSession, config: Settings, availableNow: Boolean = false): Seq[StreamingQuery] = {
    val raw = spark.readStream.format("kafka").option("kafka.bootstrap.servers", config.kafkaBootstrap)
      .option("subscribe", config.kafkaTopic).option("startingOffsets", "earliest")
      .option("maxOffsetsPerTrigger", "1000").option("failOnDataLoss", "true").load()
      .selectExpr("CAST(value AS STRING) AS raw", "topic", "partition", "offset")
      .withColumn("normalized_title", trim(get_json_object(col("raw"), "$.scholarship.title")))
    val checkpoint = checkpointPath(config)
    val uri = config.mongoUri
    val database = config.mongoDatabase
    val ingest = raw.writeStream.queryName("scholarship_catalogue")
      .option("checkpointLocation", checkpoint.resolve("catalogue").toUri.toString)
      .foreachBatch { (batch: DataFrame, batchId: Long) =>
        batch.foreachPartition((rows: Iterator[Row]) => ingestPartition(rows, uri, database, batchId))
      }
    val validate = udf((value: String, topic: String) => validEventForRoute(value, topic, database))
    val events = raw.filter(validate(col("raw"), col("topic"))).select(
      get_json_object(col("raw"), "$.source_id").alias("source_id"),
      get_json_object(col("raw"), "$.event_type").alias("event_type"),
      to_timestamp(get_json_object(col("raw"), "$.observed_at")).alias("observed_at"))
    val windows = events.withWatermark("observed_at", "10 minutes")
      .groupBy(window(col("observed_at"), "5 minutes"), col("source_id"), col("event_type")).count()
      .select(col("source_id"), col("event_type"), col("count"),
        date_format(col("window.start"), "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").alias("window_start"),
        date_format(col("window.end"), "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").alias("window_end"))
    val metrics = windows.writeStream.queryName("source_observation_windows").outputMode("update")
      .option("checkpointLocation", checkpoint.resolve("windows").toUri.toString)
      .foreachBatch { (batch: DataFrame, batchId: Long) =>
        batch.foreachPartition((rows: Iterator[Row]) => metricsPartition(rows, uri, database, batchId))
      }
    val trigger = if (availableNow) Trigger.AvailableNow() else Trigger.ProcessingTime("5 seconds")
    val first = ingest.trigger(trigger).start()
    try Seq(first, metrics.trigger(trigger).start()) catch {
      case NonFatal(error) => first.stop(); throw error
    }
  }

  private def heartbeat(config: Settings, queries: Seq[StreamingQuery], status: String): Unit = {
    val repo = new MongoRepository(config)
    try repo.db.getCollection("pipeline_status").updateOne(new Document("_id", "runtime"),
      new Document("$set", new Document("status", status).append("last_heartbeat_at", Date.from(Instant.now()))
        .append("engine", "Spark Structured Streaming").append("topic", config.kafkaTopic)
        .append("registered_queries", queries.map(_.name).asJava)
        .append("active_queries", queries.filter(_.isActive).map(_.name).asJava)), new UpdateOptions().upsert(true))
    finally repo.close()
  }

  def run(config: Settings, availableNow: Boolean = false, demo: Boolean = false): Unit = {
    val activeConfig = if (demo) SparkRuntime.demoConfig(config) else config
    val spark = SparkRuntime.session(activeConfig, "ScholarshipMapScalaStreaming")
    var queries = Seq.empty[StreamingQuery]
    val scheduler = Executors.newSingleThreadScheduledExecutor((r: Runnable) => {
      val t = new Thread(r, "scholarship-stream-heartbeat"); t.setDaemon(true); t
    })
    try {
      queries = buildQueries(spark, activeConfig, availableNow)
      val running = queries
      scheduler.scheduleAtFixedRate(new Runnable { override def run(): Unit =
        try heartbeat(activeConfig, running, "running") catch { case NonFatal(_) => () }
      }, 0, 5, TimeUnit.SECONDS)
      println(ujson.Obj("streaming" -> "started", "queries" -> ujson.Arr.from(queries.map(_.name)),
        "topic" -> activeConfig.kafkaTopic, "database" -> activeConfig.mongoDatabase).render())
      if (availableNow) {
        queries.foreach(_.awaitTermination())
        println(ujson.Obj("progress" -> ujson.Arr.from(queries.flatMap(q => Option(q.lastProgress)).map(p => ujson.read(p.json)))).render())
      } else spark.streams.awaitAnyTermination()
    } finally {
      scheduler.shutdownNow()
      scheduler.awaitTermination(6, TimeUnit.SECONDS)
      queries.filter(_.isActive).foreach(_.stop())
      try heartbeat(activeConfig, queries, "stopped") catch { case NonFatal(_) => () }
      spark.stop()
    }
  }
}
