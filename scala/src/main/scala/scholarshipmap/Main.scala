package scholarshipmap

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.security.MessageDigest
import java.time.{Duration, Instant}
import java.util.Date
import java.util.concurrent.{Executors, TimeUnit}
import org.bson.Document
import com.mongodb.client.model.UpdateOptions
import scala.util.control.NonFatal

object Main {
<<<<<<< HEAD
  def ensureTopics(config: Settings): Unit =
    KafkaTransport.ensureTopics(config, Seq(config.kafkaTopic, SparkRuntime.demoConfig(config).kafkaTopic))
=======
  def ensureTopics(config: Settings): Unit = {
    val properties = new Properties()
    properties.setProperty("bootstrap.servers", config.kafkaBootstrap)
    properties.setProperty("request.timeout.ms", "15000")
    properties.setProperty("default.api.timeout.ms", "20000")
    val admin = AdminClient.create(properties)
    try {
      val names = admin.listTopics().names().get(20, TimeUnit.SECONDS).asScala
      val missing = Seq(config.kafkaTopic, config.kafkaTopic + ".demo").filterNot(names.contains)
      if (missing.nonEmpty) {
        val result = admin.createTopics(missing.map(n => new NewTopic(n, 3, 1.toShort)).asJava)
        result.values().asScala.foreach { case (_, f) =>
          try f.get(20, TimeUnit.SECONDS)
          catch { case e: java.util.concurrent.ExecutionException if e.getCause.isInstanceOf[org.apache.kafka.common.errors.TopicExistsException] => () }
        }
      }
    } finally admin.close(Duration.ofSeconds(5))
  }
>>>>>>> ed7f58d ( fixing some data sources)

  private def repeat(config: Settings, watch: Boolean, interval: Int, schedule: Boolean)(action: => Unit): Unit = {
    require(interval >= 60, "--interval must be at least 60 seconds")
    val repo = if (watch && schedule) Some(new MongoRepository(config)) else None
    val timer = Executors.newSingleThreadScheduledExecutor((r: Runnable) => { val t = new Thread(r, "collector-heartbeat"); t.setDaemon(true); t })
    def status(values: Document): Unit = repo.foreach { r =>
      values.put("last_heartbeat_at", Date.from(Instant.now()))
      r.db.getCollection("pipeline_status").updateOne(new Document("_id", "collector_schedule"), new Document("$set", values), new UpdateOptions().upsert(true))
    }
    if (repo.nonEmpty) timer.scheduleAtFixedRate(new Runnable { def run(): Unit = try status(new Document()) catch { case NonFatal(e) => System.err.println("Collector heartbeat: " + e.getMessage) } }, 0, 15, TimeUnit.SECONDS)
    try {
      var again = true
      while (again && !Thread.currentThread().isInterrupted) {
        val started = System.nanoTime()
        val at = Instant.now()
        status(new Document("status", "running").append("run_started_at", Date.from(at)).append("interval_seconds", interval)
          .append("next_run_at", if (watch) Date.from(at.plusSeconds(interval)) else null))
        var success = true
        try action catch {
          case NonFatal(e) =>
            success = false
            if (!watch) throw e
            System.err.println("Scheduled run failed: " + e.toString)
        }
        val remaining = math.max(1000L, interval * 1000L - (System.nanoTime() - started) / 1000000L)
        status(new Document("status", if (watch) "waiting" else "finished").append("last_finished_at", Date.from(Instant.now()))
          .append("last_run_succeeded", success).append("next_run_at", if (watch) Date.from(Instant.now().plusMillis(remaining)) else null))
        again = watch
        if (again) Thread.sleep(remaining)
      }
    } finally { timer.shutdownNow(); repo.foreach(_.close()) }
  }

  private def importSnapshot(config: Settings, name: String): ujson.Value = {
    val file = Paths.get(name)
    val bytes = Files.readAllBytes(file)
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes).map(b => f"${b & 0xff}%02x").mkString
    val counts = scala.collection.mutable.Map.empty[String, Int].withDefaultValue(0)
    val repo = new MongoRepository(config)
    try {
      repo.ensureIndexes()
      new String(bytes, StandardCharsets.UTF_8).linesIterator.filter(_.trim.nonEmpty).foreach { line =>
        val record = Enrichment.curate(Domain.scholarship(ujson.read(line)))
        val result = repo.applyEvent(Events.make(record, Instant.parse(record("fetched_at").str), mode = "import", runId = Some(digest)))
        counts(result) += 1
      }
    } finally repo.close()
    ujson.Obj("mode" -> "attributed_snapshot_import", "results" -> ujson.Obj.from(counts.toSeq.map { case (k, v) => k -> ujson.Num(v) }))
  }

  def main(args: Array[String]): Unit = {
    val config = Settings.load()
    if (args.isEmpty || args(0) == "--help" || args(0) == "help") {
      println("ScholarshipMap Scala CLI: init | serve [--host 127.0.0.1 --port 8000] | collect [--sources finder iefa ... --limit 100 --sink kafka --snapshot file --watch --interval 21600] | stream [--available-now --demo] | batch [--watch --interval 900] | replay [--snapshot file --rate 10 --run-id id] | import-snapshot [--snapshot file] | verify | stats | benchmark [--snapshot file --sizes 100,250 --output file] | enrich [--input file --output dir --cache-only --max-requests 300] | health [--url http://127.0.0.1:8000]")
      return
    }
    val tokens = args.drop(1).toVector
    def flag(name: String): Boolean = tokens.contains("--" + name)
    def value(name: String, default: String): String = {
      val at = tokens.indexOf("--" + name)
      if (at < 0) default else {
        require(at + 1 < tokens.length && !tokens(at + 1).startsWith("--"), "Missing value for --" + name)
        tokens(at + 1)
      }
    }
    def optional(name: String): Option[String] = Option(value(name, null))
    def output(value: ujson.Value): Unit = println(ujson.write(value, indent = 2))
    args(0) match {
      case "init" =>
        val repo = new MongoRepository(config)
        try { repo.ensureIndexes(); repo.backfillTimestamps(); ensureTopics(config) } finally repo.close()
        println("MongoDB indexes and Kafka raw/demo topics are ready (Scala)")
      case "serve" => Api.serve(config, value("host", "127.0.0.1"), value("port", "8000").toInt)
      case "stream" => Streaming.run(config, flag("available-now"), flag("demo"))
      case "integration-test" => output(StreamingScenario.run(config))
      case "batch" => repeat(config, flag("watch"), value("interval", "900").toInt, schedule = false) { output(Batch.run(config)) }
      case "collect" =>
        val at = tokens.indexOf("--sources")
        val sourceIds = collectors.Adapters.defaultSources
        val selected = if (at < 0) sourceIds else tokens.drop(at + 1).takeWhile(!_.startsWith("--"))
        require(selected.nonEmpty && selected.forall(sourceIds.contains), "Unknown or missing source IDs")
        val limit = optional("limit").map(_.toInt)
        require(limit.forall(n => n >= 1 && n <= 500), "--limit must be 1..500")
        val sink = value("sink", "kafka")
        require(Set("kafka", "mongo").contains(sink), "--sink must be kafka or mongo")
        repeat(config, flag("watch"), value("interval", config.collectorInterval.toString).toInt, schedule = true) {
          output(Collectors.collect(config, selected, limit, sink, optional("snapshot")))
        }
      case "verify" => output(Collectors.verify(config))
      case "stats" =>
        val repo = new MongoRepository(config)
        try {
          val result = repo.streamStatus()
          result("catalogue_records") = ujson.Num(repo.db.getCollection("scholarships").countDocuments().toDouble)
          result("sources") = ujson.Arr.from(repo.sourceStatus())
          result("implementation") = "Scala"
          output(result)
        } finally repo.close()
      case "replay" => output(Replay.run(config, value("snapshot", config.root.resolve("data/sample.jsonl").toString), value("rate", "10").toDouble, optional("run-id")))
      case "import-snapshot" => output(importSnapshot(config, value("snapshot", config.root.resolve("data/sample.jsonl").toString)))
      case "benchmark" =>
        val sizes = value("sizes", "100,250").split(",").filter(_.nonEmpty).map(_.toInt).toSeq
        require(sizes.forall(n => n >= 1 && n <= 2000), "Generated benchmark sizes must be 1..2000")
        output(Benchmark.run(config, value("snapshot", config.root.resolve("data/sample.jsonl").toString), sizes,
          value("output", config.root.resolve("benchmarks/results/scala-minhash-results.json").toString)))
      case "enrich" =>
        val report = Enrichment.propose(config, value("input", config.root.resolve("data/sample.jsonl").toString), value("output", config.root.resolve(".runtime/scala-university-locations").toString), flag("cache-only"), value("max-requests", "300").toInt)
        output(report)
        require(!report.obj.get("incomplete").exists(_.bool), "Location proposal is incomplete; review unresolved evidence")
      case "refresh-boundaries" => output(Boundaries.refresh(config))
      case "health" =>
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
        val response = client.send(HttpRequest.newBuilder(URI.create(value("url", "http://127.0.0.1:8000").stripSuffix("/") + "/api/health")).timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString())
        require(response.statusCode() == 200 && ujson.read(response.body())("application").str == "scholarship-map", "API health failed")
        println(response.body())
      case other => throw new IllegalArgumentException("Unknown command: " + other + "; run --help")
    }
  }
}
