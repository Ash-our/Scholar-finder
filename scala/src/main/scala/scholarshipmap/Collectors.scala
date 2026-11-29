package scholarshipmap

import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.time.Instant
import java.util.{Date, Properties, UUID}
import java.util.concurrent.TimeUnit
import com.mongodb.client.model.UpdateOptions
import org.apache.kafka.clients.producer.{KafkaProducer, ProducerConfig, ProducerRecord}
import org.apache.kafka.common.serialization.StringSerializer
import org.bson.Document
import scholarshipmap.collectors.{Adapters, Json, LocationEnricher, PageClient, PublicClient, Verification}
import scala.collection.mutable
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal
import ujson.{Arr, Null, Obj, Value}

object Collectors {
  import Json._
  trait Store {
    def priorHash(key: String): Option[String]
    def saveHash(key: String, digest: String, observedAt: Instant): Unit
    def saveRun(source: String, summary: Obj): Unit
    def applyEvent(event: Obj): Unit
  }
  trait Publisher { def publish(key: String, event: Obj): Unit }
  private final class MongoStore(repo: MongoRepository) extends Store {
    private val state = repo.db.getCollection("collector_state")
    def priorHash(key: String): Option[String] = Option(state.find(new Document("_id", key)).first()).flatMap(doc => Option(doc.getString("content_hash")))
    def saveHash(key: String, digest: String, observedAt: Instant): Unit = {
      state.updateOne(new Document("_id", key), new Document("$set", new Document("content_hash", digest).append("last_observed_at", Date.from(observedAt))), new UpdateOptions().upsert(true)); ()
    }
    def saveRun(source: String, summary: Obj): Unit = repo.saveSourceRun(source, summary)
    def applyEvent(event: Obj): Unit = { repo.applyEvent(event); () }
  }
  private final class KafkaPublisher(config: Settings) extends Publisher with AutoCloseable {
    private val properties = new Properties()
    properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, config.kafkaBootstrap)
    properties.put(ProducerConfig.ACKS_CONFIG, "all")
    properties.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true")
    properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, classOf[StringSerializer].getName)
    properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, classOf[StringSerializer].getName)
    private val producer = new KafkaProducer[String, String](properties)
    def publish(key: String, event: Obj): Unit = { producer.send(new ProducerRecord[String, String](config.kafkaTopic, key, ujson.write(event))).get(30, TimeUnit.SECONDS); () }
    def close(): Unit = producer.close(java.time.Duration.ofSeconds(30))
  }
  def collect(config: Settings, sources: Seq[String], limit: Option[Int] = None, sink: String = "kafka", snapshot: Option[String] = None): Value = {
    require(Set("kafka", "mongo")(sink), "Collector sink must be kafka or mongo")
    val selected = if (sources.isEmpty) Adapters.defaultSources else sources
    require(selected.forall(Adapters.limits.contains), "Unknown source identifier")
    require(limit.forall(_ > 0), "Source limit must be positive")
    val repo = new MongoRepository(config)
    var producer: Option[KafkaPublisher] = None
    try {
      repo.ensureIndexes()
      producer = if (sink == "kafka") Some(new KafkaPublisher(config)) else None
      val enricher = new LocationEnricher(config.root)
      collectUsing(config, selected, limit, sink, snapshot, new MongoStore(repo), producer, source => new PublicClient(Adapters.hosts(source, config.root), config.requestDelay), () => new PublicClient(Verification.rules(config.root).obj.values.map(v => URI.create(str(v, "url")).getHost).toSeq.distinct, config.requestDelay), record => enricher.enrich(record)._1)
    } finally { try producer.foreach(_.close()) finally repo.close() }
  }
  /** Stable orchestration seam for fixture collection and durable-ack regression tests. */
  private[scholarshipmap] def collectUsing(config: Settings, sources: Seq[String], limit: Option[Int], sink: String, snapshot: Option[String], store: Store, publisher: Option[Publisher], sourceClient: String => PageClient, verificationClient: () => PageClient, enrich: Obj => Obj): Value = {
    val records = mutable.ArrayBuffer.empty[Obj]; val summaries = mutable.ArrayBuffer.empty[Obj]
    val runId = UUID.randomUUID().toString.replace("-", ""); val knownRules = Verification.rules(config.root)
    sources.distinct.foreach { source =>
      val sourceLimit = limit.getOrElse(Adapters.limits.getOrElse(source, throw new IllegalArgumentException(s"Unknown source: $source")))
      val started = Instant.now(); val errors = mutable.ArrayBuffer.empty[Obj]
      val onError: Adapters.OnError = (url, error) => {
        errors += Obj("url" -> url, "error" -> Option(error.getMessage).getOrElse(error.toString).take(300))
        System.err.println(s"[$source] partial error: $url: ${Option(error.getMessage).getOrElse(error.toString)}")
      }
      store.saveRun(source, Obj("status" -> "running", "last_started_at" -> started.toString, "planned_limit" -> sourceLimit, "sink" -> sink, "run_id" -> runId))
      var client: Option[PageClient] = None; var verifier: Option[PageClient] = None
      val summary = try {
        client = Some(sourceClient(source)); verifier = Some(verificationClient())
        println(s"[$source] collecting up to $sourceLimit public listings")
        val collected = Adapters.collect(source, config.root, client.get, sourceLimit, started, onError)
        require(collected.nonEmpty, "No records parsed; source format or availability needs checking")
        var sent = 0; var unchanged = 0
        collected.foreach { raw =>
          val curated = Enrichment.curate(raw, config.root)
          val verified = if (source == "official") curated else Verification.verifyOne(curated, knownRules, verifier.get, onError)
          val record = Domain.scholarship(enrich(verified)); records += record
          val key = str(record, "source_id") + ":" + str(record, "source_record_id"); val prior = store.priorHash(key); val digest = Events.contentHash(record)
          if (prior.contains(digest)) unchanged += 1
          else {
            val event = Events.make(record, started, if (prior.nonEmpty) "updated" else "discovered", if (publisher.nonEmpty) "live" else "import", Some(runId))
            publisher match { case Some(producer) => producer.publish(str(record, "id"), event); case None => store.applyEvent(event) }
            // A failed sink must never advance collector change-detection state.
            store.saveHash(key, digest, started); sent += 1
          }
        }
        Obj("status" -> (if (errors.nonEmpty) "partial" else "ok"), "last_started_at" -> started.toString, "last_success_at" -> Instant.now().toString, "records" -> collected.size, "published" -> sent, "unchanged" -> unchanged, "errors" -> Arr.from(errors), "sink" -> sink, "run_id" -> runId)
      } catch { case NonFatal(error) => Obj("status" -> "error", "last_started_at" -> started.toString, "last_error_at" -> Instant.now().toString, "error" -> Option(error.getMessage).getOrElse(error.toString).take(500), "errors" -> Arr.from(errors), "sink" -> sink, "run_id" -> runId) }
      finally { try client.foreach(_.close()) finally verifier.foreach(_.close()) }
      store.saveRun(source, summary); summaries += merge(Obj("source_id" -> source), summary)
      println(ujson.write(summaries.last))
    }
    snapshot.foreach { path =>
      val target = Paths.get(path).toAbsolutePath.normalize(); Files.createDirectories(target.getParent)
      Files.writeString(target, records.map(ujson.write(_)).mkString("", "\n", if (records.nonEmpty) "\n" else ""), StandardCharsets.UTF_8)
    }
    if (summaries.exists(summary => str(summary, "status") == "error")) throw new IllegalStateException("One or more sources failed; see source run records: " + ujson.write(Arr.from(summaries)))
    Arr.from(summaries)
  }

  def verify(config: Settings): Value = {
    val known = Verification.rules(config.root); val repo = new MongoRepository(config)
    val client = new PublicClient(known.obj.values.map(rule => URI.create(str(rule, "url")).getHost).toSeq.distinct, config.requestDelay)
    var producer: Option[KafkaPublisher] = None
    val errors = mutable.ArrayBuffer.empty[Obj]; var published = 0
    try {
      producer = Some(new KafkaPublisher(config)); val store = new MongoStore(repo)
      repo.records(Obj("id" -> Obj("$in" -> strings(known.obj.keys)))).foreach { record =>
        val checkedAt = Instant.now()
        val verified = Verification.verifyOne(record, known, client, (url, error) => errors += Obj("url" -> url, "error" -> Option(error.getMessage).getOrElse(error.toString).take(200)), checkedAt)
        if (verified("official_verified_at") != record("official_verified_at") || verified("reported_status") != record("reported_status") || verified("open_evidence") != record("open_evidence")) {
          producer.get.publish(str(verified, "id"), Events.make(verified, checkedAt, "updated", "live"))
          store.saveHash(str(record, "source_id") + ":" + str(record, "source_record_id"), Events.contentHash(verified), checkedAt); published += 1
        }
      }
      val report = Obj("verified_and_published" -> published, "errors" -> Arr.from(errors), "checked_at" -> Instant.now().toString)
      repo.db.getCollection("verification_runs").insertOne(MongoRepository.toDocument(report))
      report
    } finally { try producer.foreach(_.close()) finally { client.close(); repo.close() } }
  }
}
