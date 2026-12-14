package scholarshipmap

import com.mongodb.client.model.UpdateOptions
import java.nio.file.{Path, Paths}
import java.time.Instant
import java.util.Date
import java.util.concurrent.{Executors, TimeUnit}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.streaming.{StreamingQuery, Trigger}
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal
import scala.util.Try

/** One Kafka source definition, two independently checkpointed streaming queries. */
object Streaming {
  private def demo(topic: String, database: String): Boolean =
    topic.endsWith(".demo") && database.endsWith("_demo")

  def checkpointPath(config: Settings): Path = {
    val namespace = if (demo(config.kafkaTopic, config.mongoDatabase)) "demo" else "live"
    Paths.get(config.checkpointDir).toAbsolutePath.resolve("scala").resolve(namespace)
  }

  // Both consumers use the same domain normalization and replay boundary.
  private[scholarshipmap] def decode(raw: String, topic: String, database: String): Try[ujson.Obj] = Try {
    val event = Domain.event(ujson.read(raw))
    require(event("mode").str != "replay" || demo(topic, database),
      "Replay events require both a .demo topic and a separate database ending in _demo")
    event
  }

  def validEventJson(raw: String): Boolean = Try(Domain.event(ujson.read(raw))).isSuccess
  def validEventForRoute(raw: String, topic: String, database: String): Boolean = decode(raw, topic, database).isSuccess
  def windowKey(source: String, eventType: String, start: String): String = ObservationWindows.key(source, eventType, start)

  def buildQueries(spark: SparkSession, config: Settings, availableNow: Boolean = false): Seq[StreamingQuery] = {
    val raw = spark.readStream.format("kafka").option("kafka.bootstrap.servers", config.kafkaBootstrap)
      .option("subscribe", config.kafkaTopic).option("startingOffsets", "earliest")
      .option("maxOffsetsPerTrigger", "1000").option("failOnDataLoss", "true").load()
      .selectExpr("CAST(value AS STRING) AS raw", "topic", "partition", "offset")

    val trigger = if (availableNow) Trigger.AvailableNow() else Trigger.ProcessingTime("5 seconds")
    val root = checkpointPath(config)
    val uri = config.mongoUri
    val database = config.mongoDatabase

    def start(frame: DataFrame, name: String, checkpoint: String, mode: String)
             (write: (Iterator[Row], MongoRepository, Long) => Unit): StreamingQuery =
      frame.writeStream.queryName(name).outputMode(mode).trigger(trigger)
        .option("checkpointLocation", root.resolve(checkpoint).toUri.toString)
        .foreachBatch { (batch: DataFrame, id: Long) =>
          batch.foreachPartition { rows: Iterator[Row] =>
            val repo = SparkRuntime.repository(uri, database)
            try write(rows, repo, id) finally repo.close()
          }
        }.start()

    val catalogue = start(raw, "scholarship_catalogue", "catalogue", "append")(ScholarshipCatalogue.write)
    try {
      val totals = ObservationWindows.aggregate(raw, database)
      Seq(catalogue, start(totals, "source_observation_windows", "windows", "update")(ObservationWindows.write))
    } catch {
      case NonFatal(error) => catalogue.stop(); throw error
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
