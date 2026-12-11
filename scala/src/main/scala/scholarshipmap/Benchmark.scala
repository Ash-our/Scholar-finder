package scholarshipmap

import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.time.Instant
import java.util.concurrent.{Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicLong
import org.apache.spark.sql.Row
import org.apache.spark.sql.types.{StringType, StructField, StructType}
import scala.jdk.CollectionConverters._

object Benchmark {
  /** Actual sampled JVM memory, including Spark in local mode; never labelled RSS. */
  final class PeakMemory extends AutoCloseable {
    private val bean = ManagementFactory.getMemoryMXBean
    private def used: Long = bean.getHeapMemoryUsage.getUsed + bean.getNonHeapMemoryUsage.getUsed
    val baseline: Long = used
    private val value = new AtomicLong(baseline)
    private val timer = Executors.newSingleThreadScheduledExecutor((r: Runnable) => {
      val thread = new Thread(r, "benchmark-memory-sampler"); thread.setDaemon(true); thread
    })
    private def sample(): Unit = { val current = used; value.accumulateAndGet(current, math.max(_: Long, _: Long)); () }
    timer.scheduleAtFixedRate(new Runnable { override def run(): Unit = sample() }, 0, 100, TimeUnit.MILLISECONDS)
    def peak: Long = value.get()
    override def close(): Unit = { sample(); timer.shutdownNow(); timer.awaitTermination(2, TimeUnit.SECONDS); () }
  }

  private val fields = Seq("id", "title", "provider", "description", "official_url", "cycle")
  private def string(record: ujson.Obj, field: String): String = record.obj.get(field).filter(_ != ujson.Null).map(_.str).getOrElse("")

  def workloads(records: Seq[ujson.Obj], sizes: Seq[Int]): Seq[(String, Seq[ujson.Obj])] = {
    require(records.nonEmpty || sizes.isEmpty,
      "Cannot generate benchmark variants from an empty source snapshot")
    val real = records.map(record => ujson.Obj.from(fields.map(field => field -> ujson.Str(string(record, field)))))
    Seq("real_collected" -> real) ++ sizes.map { size =>
      s"generated_variants_$size" -> (0 until size).map { index =>
        val base = real(index % real.size)
        val copy = ujson.read(base.render()).obj
        copy.update("id", ujson.Str(f"generated-$index%06d"))
        copy.update("description", ujson.Str(base("description").str + s" benchmark variant group${index / real.size}"))
        ujson.Obj.from(copy)
      }
    }
  }
  private def ratio(numerator: Int, denominator: Int): ujson.Value =
    if (denominator == 0) ujson.Null else ujson.Num(numerator.toDouble / denominator)

  def run(config: Settings, snapshot: String, sizes: Seq[Int], output: String): ujson.Value = {
    require(sizes.forall(size => size >= 1 && size <= 2000), "Generated benchmark sizes must be 1..2000")
    val (bytes, records) = Replay.snapshotRecords(snapshot)
    val sourceHash = SparkRuntime.sha256(bytes)
    val frozen = config.root.resolve("benchmarks/snapshots").resolve(sourceHash.take(16) + ".jsonl")
    Files.createDirectories(frozen.getParent)
    if (!Files.exists(frozen)) Files.write(frozen, bytes, StandardOpenOption.CREATE_NEW)
    else require(java.util.Arrays.equals(Files.readAllBytes(frozen), bytes), "Frozen snapshot hash collision or changed snapshot")
    val target = Paths.get(output).toAbsolutePath
    require(target != Paths.get(snapshot).toAbsolutePath && target != frozen.toAbsolutePath, "Benchmark output must not overwrite its source")
    val spark = SparkRuntime.session(config, "ScholarshipMapScalaMinHashEvaluation", withConnectors = false)
    val results = Vector.newBuilder[ujson.Value]
    val started = Instant.now()
    val thresholds = Seq(0.65, 0.80)
    val tables = Seq(4, 8, 16, 32)
    val schema = StructType(fields.map(StructField(_, StringType, nullable = false)))
    try workloads(records, sizes).foreach { case (label, workload) =>
      val featureBytes = workload.iterator.map { record =>
        Similarity.tokenSet(Seq("title", "provider", "description").map(string(record, _)).mkString(" "))
          .iterator.map(_.getBytes(StandardCharsets.UTF_8).length.toLong).sum
      }.sum

      val exact = thresholds.map { threshold =>
        val memory = new PeakMemory
        val begin = System.nanoTime()
        var preparationSeconds = 0.0
        var searchSeconds = 0.0
        val truth = try {
          val prepStart = System.nanoTime()
          val features = workload.map(record =>
            string(record, "id") -> Similarity.tokenSet(
              Seq("title", "provider", "description").map(string(record, _)).mkString(" ")
            )
          ).toMap
          require(features.size == workload.size, "Benchmark snapshot must have unique record IDs")
          preparationSeconds = (System.nanoTime() - prepStart).toDouble / 1e9
          val searchStart = System.nanoTime()
          val pairs = Similarity.exactPairs(features, threshold)
          searchSeconds = (System.nanoTime() - searchStart).toDouble / 1e9
          pairs
        } finally memory.close()

        val elapsed = (System.nanoTime() - begin).toDouble / 1e9
        results += ujson.Obj(
          "workload" -> label,
          "generated" -> (label != "real_collected"),
          "records" -> workload.size,
          "method" -> "exhaustive_exact_jaccard",
          "similarity_threshold" -> threshold,
          "pairs" -> truth.size,
          "preparation_seconds" -> preparationSeconds,
          "algorithm_seconds" -> searchSeconds,
          "seconds" -> elapsed,
          "observed_jvm_peak_used_bytes" -> ujson.Num(memory.peak.toDouble),
          "jvm_baseline_used_bytes" -> ujson.Num(memory.baseline.toDouble),
          "observed_jvm_peak_delta_bytes" -> ujson.Num(math.max(0L, memory.peak - memory.baseline).toDouble),
          "raw_token_utf8_payload_bytes" -> ujson.Num(featureBytes.toDouble)
        )
        threshold -> truth
      }.toMap

      for (numTables <- tables; threshold <- thresholds) {
        var candidates: Similarity.Candidates = null
        val memory = new PeakMemory
        val begin = System.nanoTime()
        var preparationSeconds = 0.0
        try {
          val prepStart = System.nanoTime()
          val frame = spark.createDataFrame(
            workload.map(record => Row.fromSeq(fields.map(string(record, _)))).asJava,
            schema
          )
          preparationSeconds = (System.nanoTime() - prepStart).toDouble / 1e9

          val algorithmStart = System.nanoTime()
          candidates = Similarity.candidateFrame(frame, numTables, threshold)
          val found = candidates.pairs
            .map(_.select("left_id", "right_id").collect().map(row => row.getString(0) -> row.getString(1)).toSet)
            .getOrElse(Set.empty[(String, String)])
          val algorithmSeconds = (System.nanoTime() - algorithmStart).toDouble / 1e9
          val elapsed = (System.nanoTime() - begin).toDouble / 1e9

          val truth = exact(threshold)
          val tp = (found intersect truth).size
          val fp = (found -- truth).size
          val fn = (truth -- found).size
          val negatives = workload.size * (workload.size - 1) / 2 - truth.size
          val row = ujson.Obj.from(candidates.parameters.obj)
          Seq[(String, ujson.Value)](
            "workload" -> ujson.Str(label),
            "generated" -> ujson.Bool(label != "real_collected"),
            "records" -> ujson.Num(workload.size),
            "method" -> ujson.Str("spark_minhash_lsh"),
            "pairs" -> ujson.Num(found.size),
            "true_positives" -> ujson.Num(tp),
            "false_positives" -> ujson.Num(fp),
            "false_negatives" -> ujson.Num(fn),
            "precision" -> ratio(tp, found.size),
            "recall" -> ratio(tp, truth.size),
            "false_positive_rate" -> ratio(fp, negatives),
            "false_negative_rate" -> ratio(fn, truth.size),
            "preparation_seconds" -> ujson.Num(preparationSeconds),
            "algorithm_seconds" -> ujson.Num(algorithmSeconds),
            "seconds" -> ujson.Num(elapsed),
            "observed_jvm_peak_used_bytes" -> ujson.Num(memory.peak.toDouble),
            "jvm_baseline_used_bytes" -> ujson.Num(memory.baseline.toDouble),
            "observed_jvm_peak_delta_bytes" -> ujson.Num(math.max(0L, memory.peak - memory.baseline).toDouble),
            "signature_payload_estimate_bytes" -> ujson.Num(candidates.parameters("records").num * numTables * 8),
            "raw_token_utf8_payload_bytes" -> ujson.Num(featureBytes.toDouble)
          ).foreach { case (key, value) => row(key) = value }
          results += row
          println(ujson.Obj.from(Seq("workload", "num_hash_tables", "similarity_threshold", "seconds", "recall")
            .map(key => key -> row(key))).render())
        } finally {
          memory.close()
          if (candidates != null) candidates.cached.foreach(_.unpersist())
        }
      }
    } finally spark.stop()
    val report = ujson.Obj("started_at" -> started.toString, "finished_at" -> Instant.now().toString,
      "snapshot" -> ("snapshots/" + frozen.getFileName.toString), "snapshot_sha256" -> sourceHash,
      "real_source_records" -> records.size, "seed" -> 17, "spark_version" -> "4.0.3", "runtime" -> "Scala 2.13.16 / JVM",
      "results" -> ujson.Arr.from(results.result()), "methodology" -> ujson.Obj(
        "error" -> "Final approximate candidates are compared to exhaustive raw-token Jaccard pairs at identical thresholds. Undefined rates are null.",
        "timing" -> "Both methods are timed from raw workload records to collected pairs. Exact reports JVM token preparation and exhaustive pair search separately. MinHash reports DataFrame construction separately from Spark tokenization, CountVectorizer, MinHash indexing, similarity join and collection. The seconds field is the end-to-end duration. Spark startup and source loading are excluded for both.",
        "memory" -> "Actual JVM heap plus nonheap used bytes are sampled every 100ms. Both baseline, sampled peak and peak-minus-baseline delta are reported. This includes local Spark/runtime allocations; it is neither process RSS nor isolated index memory. Remote executors, native buffers and unsampled allocation peaks are excluded. Signature payload is an estimate; raw token UTF-8 payload excludes object/container overhead.",
        "interpretation" -> "Small real datasets may favor exact Jaccard. Generated workloads are declared variants, not genuine additional scholarships. No speedup or accuracy is assumed."))
    Files.createDirectories(target.getParent)
    Files.writeString(target, report.render(indent = 2), StandardCharsets.UTF_8)
    println(s"Benchmark results: $target")
    report
  }
}
