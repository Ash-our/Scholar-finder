package scholarshipmap

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import ujson.{Arr, Obj}

/** Repeat the review on a pinned Git input without changing MongoDB or the public catalogue. */
object CrossSourceEvaluation {
  import CrossSource._
  private type Ids = (String, String)
  private val inputHash = "1fac3399a36eb6883256475049a9f6e93ab81d07e5d80f23b5b92f87d8454054"
  private val root = Path.of("benchmarks")
  private val labelsPath = root.resolve("snapshots/cross-source-review-2026-12-26.tsv")

  def main(args: Array[String]): Unit = {
    require(args.length == 2, "Pass the frozen catalogue path and an output JSON path")
    val bytes = Files.readAllBytes(Path.of(args(0)))
    require(SparkRuntime.sha256(bytes) == inputHash, "Use the 9df1684 Git snapshot, see benchmarks/README.md")
    val records = ujson.read(bytes)("items").arr.toVector.map { item =>
      def text(key: String) = item(key).strOpt.getOrElse("")
      Listing(text("id"), text("source_id"), text("title"), text("provider"), text("official_url"),
        text("cycle"), text("deadline"), item("degrees").arr.map(_.str).toVector)
    }.sortBy(_.id)
    val sources = records.map(row => row.id -> row.source_id).toMap
    require(sources.size == 543 && records.size == sources.size && sources.values.toSet.size == 14)

    val reviews = Files.readAllLines(labelsPath).asScala.tail.map { line =>
      val columns = line.split("\t", -1)
      require(columns.length == 4 && columns(3).nonEmpty)
      val (a, b, label) = (columns(0), columns(1), columns(2))
      require(a < b && sources(a) != sources(b) && Set("likely", "different", "uncertain")(label))
      (a, b) -> label
    }
    val labels = reviews.toMap
    require(labels.size == reviews.size)

    // Exhaustively score pairs without consulting the production block keys.
    val prepared = records.map(prepare)
    val cross = (for {
      i <- prepared.indices.iterator
      j <- (i + 1 until prepared.size).iterator
      a = prepared(i)
      b = prepared(j)
      if a.row.source_id != b.row.source_id
    } yield (a, b)).toVector
    val exhaustive = cross.flatMap { case (a, b) => candidate(a, b) }.toSet
    val shared = cross.collect { case (a, b) if a.row.official_url.nonEmpty && a.row.official_url == b.row.official_url =>
      a.row.id -> b.row.id
    }.toSet
    val baseline = ujson.read(Files.readString(root.resolve("results/scala-minhash-543-2026-12-26.json")))
    val lsh = baseline("production")("pair_ids").arr.map(p => p(0).str -> p(1).str).toSet
    val acrossSources = lsh.filter { case (a, b) => sources(a) != sources(b) }

    val spark = SparkRuntime.session(Settings.load(), "CrossSourceEvaluation", withConnectors = false)
    val pairs = try {
      import spark.implicits._
      SparkCrossSource.pairs(records.toDF()).collect().toVector.sortBy(p => (p.left_id, p.right_id))
    } finally spark.stop()
    val found = pairs.map(p => p.left_id -> p.right_id).toSet
    require(found.size == pairs.size && pairs.toSet == exhaustive, "Blocking lost or repeated a pair")
    require(found.subsetOf(labels.keySet), "Review every proposed pair in this snapshot")
    require(shared.subsetOf(found), "An exact shared link was missed on this snapshot")
    require(labels.forall { case (key, label) =>
      label == "uncertain" || (label == "likely") == found(key)
    }, "Review a changed decision on the labelled cases")

    def score(ids: Set[Ids]): Obj = {
      def count(label: String) = ids.count(key => labels.get(key).contains(label))
      Obj("pairs" -> ids.size, "likely" -> count("likely"), "different" -> count("different"),
        "uncertain" -> count("uncertain"))
    }
    val report = Obj("input_sha256" -> inputHash, "labels_sha256" -> SparkRuntime.sha256(Files.readAllBytes(labelsPath)),
      "records" -> sources.size, "sources" -> sources.values.toSet.size, "cross_source_comparisons" -> cross.size,
      "review_sample" -> score(labels.keySet), "minhash_total" -> lsh.size, "minhash_cross_source" -> score(acrossSources),
      "identical_url" -> score(shared), "exhaustive_rule_matches" -> exhaustive.size,
      "spark_cross_source" -> score(found), "review_pairs" -> Arr.from(pairs.map { p =>
        Obj("left" -> p.left_id, "right" -> p.right_id, "reason" -> p.reason, "cycle" -> p.cycle,
          "deadline" -> p.deadline, "label" -> labels(p.left_id -> p.right_id))
      }))
    Files.writeString(Path.of(args(1)), report.render(indent = 2) + "\n")
    println(report("spark_cross_source").render())
  }
}
