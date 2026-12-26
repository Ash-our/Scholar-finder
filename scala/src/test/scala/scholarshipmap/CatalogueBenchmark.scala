package scholarshipmap

import java.nio.file.{Files, StandardOpenOption}
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.Using
import ujson.{Arr, Obj}

/** Read a single completed Spark SQL run. Benchmark the same fields as production.
  * Keep source text in the ignored runtime and publish only token equality sets.
  */
object CatalogueBenchmark {
  private val fields = Seq("id", "source_id", "source_record_id", "source_url", "title",
    "provider", "description", "official_url", "cycle")

  private def capture(config: Settings): (Obj, Seq[Obj], Set[(String, String)]) =
    Using.resource(new MongoRepository(config)) { repo =>
      val meta = repo.insights().getOrElse(throw new IllegalStateException("Run the Spark batch first"))
      val run = meta("snapshot_run_id").str
      require(meta("lsh_run_id").str == run)
      val records = repo.insightRecords(Obj(), run).sortBy(_("id").str)
      val cursor = repo.db.getCollection("near_duplicate_candidates").find(new Document("run_id", run))
      val candidates = Using.resource(cursor.iterator())(_.asScala.map { row =>
        row.getString("left_id") -> row.getString("right_id")
      }.toSet)
      require(records.size == meta("total_listings").num && candidates.size == meta("near_duplicate_pairs").num,
        "Incomplete materialization or overlapping batch publication")
      (meta, records, candidates)
    }

  def main(args: Array[String]): Unit = {
    require(args.isEmpty)
    val config = Settings.load().copy(sparkMaster = "local[2]")
    val (meta, records, livePairs) = capture(config)
    val ids = records.map(_("id").str)
    val fallback = ujson.read(Files.readString(config.root.resolve("data/pages-catalogue.json")))
    require(ids.distinct.size == 543 && ids.size == 543 && ids == fallback("items").arr.map(_("id").str).sorted,
      "Expected all 543 distinct Git catalogue IDs in the Spark snapshot")

    val root = Files.createTempDirectory(Files.createDirectories(config.root.resolve(".runtime")), "minhash-")
    val snapshot = root.resolve("input.jsonl")
    val lines = records.map(r => Obj.from(fields.map(k => k -> r(k))).render())
    Files.writeString(snapshot, lines.mkString("", "\n", "\n"), StandardOpenOption.CREATE_NEW)
    val tokens = records.map { r =>
      Similarity.tokenSet(Seq("title", "provider", "description").map(k => r(k).str).mkString(" "))
    }
    require(tokens.forall(_.nonEmpty))
    val vocab = tokens.flatten.distinct.sorted.zipWithIndex.toMap
    val features = ids.zip(tokens).map { case (id, words) =>
      Obj("id" -> id, "tokens" -> Arr.from(words.toVector.map(vocab).sorted)).render()
    }
    val featureFile = Files.writeString(root.resolve("tokens.jsonl"), features.mkString("", "\n", "\n"))
    val params = meta("lsh_parameters")
    require(params("records").num == records.size && params("vocabulary_size").num == vocab.size)
    val exact = Similarity.exactPairs(ids.zip(tokens).toMap, params("similarity_threshold").num)
    val production = Obj("parameters" -> params, "pairs" -> livePairs.size, "reference" -> exact.size,
      "true_positives" -> (exact intersect livePairs).size, "false_positives" -> (livePairs -- exact).size,
      "false_negatives" -> (exact -- livePairs).size,
      "pair_ids" -> Arr.from(livePairs.toVector.sorted.map { case (a, b) => Arr(a, b) }))
    val report = Obj("materialization" -> meta("snapshot_run_id"), "computed_at" -> meta("computed_at"),
      "records" -> ids.size, "source_count" -> records.map(_("source_id").str).distinct.size,
      "nonempty_descriptions" -> records.count(_("description").str.nonEmpty),
      "unordered_pairs" -> ids.size * (ids.size - 1) / 2, "production" -> production,
      "input_sha256" -> SparkRuntime.sha256(Files.readAllBytes(snapshot)),
      "tokens_sha256" -> SparkRuntime.sha256(Files.readAllBytes(featureFile)),
      "java" -> System.getProperty("java.version"), "master" -> config.sparkMaster,
      "max_heap_bytes" -> Runtime.getRuntime.maxMemory().toDouble, "iterations" -> Arr())
    println(s"Running catalogue benchmark under $root")
    // One warm-up and three timed repetitions in one JVM. No generated variants.
    for (i <- 0 to 3) {
      val run = Benchmark.run(config.copy(root = root), snapshot.toString, Nil, root.resolve(s"run-$i.json").toString)
      require(run("snapshot_sha256") == report("input_sha256"))
      val results = run("results").arr
      require(results.size == 10 && results.forall(r => !r("generated").bool && r("records").num == ids.size))
      if (i == 0) Seq("spark_version", "runtime", "seed", "methodology").foreach(key => report(key) = run(key))
      report("iterations").arr += Obj("warmup" -> (i == 0), "started_at" -> run("started_at"),
        "finished_at" -> run("finished_at"), "results" -> run("results"))
    }
    println(Files.writeString(root.resolve("report.json"), report.render(indent = 2) + "\n"))
  }
}
