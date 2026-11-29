package scholarshipmap

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.time.Instant
import java.util.{Date, Properties, UUID}
import java.util.concurrent.TimeUnit
import com.mongodb.client.model.UpdateOptions
import org.apache.kafka.clients.admin.{AdminClient, NewTopic}
import org.apache.kafka.clients.producer.{KafkaProducer, ProducerRecord}
import org.apache.kafka.common.errors.TopicExistsException
import org.bson.Document
import scala.jdk.CollectionConverters._

object Replay {
  /** Match datetime.timedelta's microsecond rounding so legacy replay IDs survive. */
  private[scholarshipmap] def observedAt(base: Instant, index: Int, rate: Double): Instant = {
    val offset = Math.rint(index.toDouble / rate * 1000000.0)
    require(offset.isFinite && offset <= Long.MaxValue.toDouble / 1000, "Replay schedule exceeds supported timestamp range")
    base.plusNanos(offset.toLong * 1000)
  }

  def producer(config: Settings): KafkaProducer[String, String] = {
    val properties = new Properties()
    properties.setProperty("bootstrap.servers", config.kafkaBootstrap)
    properties.setProperty("key.serializer", "org.apache.kafka.common.serialization.StringSerializer")
    properties.setProperty("value.serializer", "org.apache.kafka.common.serialization.StringSerializer")
    properties.setProperty("acks", "all")
    properties.setProperty("enable.idempotence", "true")
    properties.setProperty("delivery.timeout.ms", "30000")
    properties.setProperty("request.timeout.ms", "15000")
    new KafkaProducer[String, String](properties)
  }

  def ensureTopic(config: Settings, topic: String): Unit = {
    val properties = new Properties()
    properties.setProperty("bootstrap.servers", config.kafkaBootstrap)
    properties.setProperty("request.timeout.ms", "15000")
    val admin = AdminClient.create(properties)
    try {
      if (!admin.listTopics().names().get(30, TimeUnit.SECONDS).contains(topic)) {
        try admin.createTopics(Seq(new NewTopic(topic, 3, 1.toShort)).asJava).all().get(30, TimeUnit.SECONDS)
        catch { case error: java.util.concurrent.ExecutionException if error.getCause.isInstanceOf[TopicExistsException] => () }
      }
    } finally admin.close()
  }

  def snapshotRecords(snapshot: String): (Array[Byte], Seq[ujson.Obj]) = {
    val bytes = Files.readAllBytes(Paths.get(snapshot))
    val records = new String(bytes, StandardCharsets.UTF_8).linesIterator.filter(_.trim.nonEmpty)
      .map(line => Domain.scholarship(ujson.read(line))).toVector
    require(records.nonEmpty, "A nonempty attributed snapshot is required")
    bytes -> records
  }

  def run(config: Settings, snapshot: String, rate: Double, runId: Option[String]): ujson.Value = {
    require(rate.isFinite && rate > 0 && rate <= 1000, "Replay rate must be in (0, 1000]")
    val (bytes, records) = snapshotRecords(snapshot)
    val demo = SparkRuntime.demoConfig(config)
    require(demo.mongoDatabase.endsWith("_demo") && demo.kafkaTopic.endsWith(".demo"), "Replay requires a demo database and topic")
    val id = runId.getOrElse(UUID.randomUUID().toString.replace("-", ""))
    require(id.nonEmpty && id.length <= 150, "Replay run ID must contain 1..150 characters")
    val digest = SparkRuntime.sha256(bytes)
    val repo = new MongoRepository(demo)
    var kafka: KafkaProducer[String, String] = null
    try {
      val existing = repo.db.getCollection("replay_runs").find(new Document("_id", id)).first()
      // Older replay commands kept this marker in the live database. Read it
      // only when explicitly retrying that run; all new metadata stays in demo.
      val legacy = if (existing == null && runId.nonEmpty && config.mongoDatabase != demo.mongoDatabase) {
        val legacyRepo = new MongoRepository(config)
        try Option(legacyRepo.db.getCollection("replay_runs").find(new Document("_id", id)).first())
        finally legacyRepo.close()
      } else None
      legacy.foreach { marker =>
        require(marker.getString("snapshot_sha256") == digest && marker.get("rate").asInstanceOf[Number].doubleValue() == rate,
          "This run ID already identifies another legacy snapshot/rate")
      }
      val initial = new Document("base_time", legacy.map(_.getDate("base_time")).getOrElse(Date.from(Instant.now())))
        .append("snapshot_sha256", digest).append("rate", Double.box(rate)).append("topic", demo.kafkaTopic)
      repo.db.getCollection("replay_runs").updateOne(new Document("_id", id),
        new Document("$setOnInsert", initial), new UpdateOptions().upsert(true))
      val stored = repo.db.getCollection("replay_runs").find(new Document("_id", id)).first()
      require(stored.getString("snapshot_sha256") == digest && stored.get("rate").asInstanceOf[Number].doubleValue() == rate &&
        Option(stored.getString("topic")).forall(_ == demo.kafkaTopic), "This run ID already identifies another snapshot/rate/topic")
      val baseTime = stored.getDate("base_time").toInstant
      ensureTopic(demo, demo.kafkaTopic)
      kafka = producer(demo)
      val started = System.nanoTime()
      records.zipWithIndex.foreach { case (record, index) =>
        val scheduledNanos = math.round(index.toDouble * 1000000000.0 / rate)
        val remaining = scheduledNanos - (System.nanoTime() - started)
        if (remaining > 0) TimeUnit.NANOSECONDS.sleep(remaining)
        val event = Events.make(record, observedAt(baseTime, index, rate), mode = "replay", runId = Some(id))
        kafka.send(new ProducerRecord[String, String](demo.kafkaTopic, record("id").str, event.render())).get(30, TimeUnit.SECONDS)
      }
      kafka.flush()
      val result = ujson.Obj("mode" -> "replay", "topic" -> demo.kafkaTopic, "database" -> demo.mongoDatabase,
        "run_id" -> id, "records" -> records.size, "rate_per_second" -> rate, "snapshot_sha256" -> digest)
      println(result.render()); result
    } finally {
      if (kafka != null) kafka.close(java.time.Duration.ofSeconds(30))
      repo.close()
    }
  }
}
