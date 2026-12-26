package scholarshipmap

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._

class CatalogueBenchmarkSuite extends munit.FunSuite {
  test("the frozen 543-listing feature sets reproduce the exhaustive references and deployed candidate IDs") {
    val root = Path.of("benchmarks")
    val file = root.resolve("snapshots/minhash-543-2026-12-26.jsonl")
    val report = ujson.read(Files.readString(root.resolve("results/scala-minhash-543-2026-12-26.json")))
    assertEquals(SparkRuntime.sha256(Files.readAllBytes(file)), report("tokens_sha256").str)
    val rows = Files.readAllLines(file).asScala.map { line =>
      val row = ujson.read(line)
      val values = row("tokens").arr.map(_.num.toInt)
      assert(values.nonEmpty && values.distinct == values)
      row("id").str -> values.toSet
    }.toVector
    assertEquals(rows.map(_._1).distinct.size, 543)
    assertEquals(rows.size, 543)
    assertEquals(rows.flatMap(_._2).distinct.size, 16312)

    // Cross-multiply integer cardinalities independently of the production Jaccard code.
    val scores = for {
      i <- rows.indices.iterator
      j <- (i + 1 until rows.size).iterator
      (a, left) = rows(i)
      (b, right) = rows(j)
      common = left.count(right.contains)
      union = left.size + right.size - common
      if 100 * common >= 65 * union
    } yield ((a, b), 100 * common >= 80 * union)
    val reference = scores.toMap
    assertEquals(reference.size, 58)
    assertEquals(reference.values.count(identity), 7)
    val deployed = report("production")("pair_ids").arr.map(pair => pair(0).str -> pair(1).str)
    assertEquals(deployed.size, reference.size)
    assertEquals(deployed.toSet, reference.keySet)

    val trials = report("iterations").arr
    assertEquals(trials.map(_("warmup").bool).toList, List(true, false, false, false))
    trials.foreach { trial =>
      val results = trial("results").arr
      assertEquals(results.size, 10)
      assert(results.forall(r => r("seconds").num > 0 && !r("generated").bool && r("records").num == 543))
      for ((threshold, count) <- Seq(0.65 -> 58, 0.80 -> 7)) {
        val entries = results.filter(_("similarity_threshold").num == threshold)
        val (exact, lsh) = entries.partition(_("method").str == "exhaustive_exact_jaccard")
        assertEquals(exact.map(_("pairs").num.toInt).toList, List(count))
        assertEquals(lsh.map(_("num_hash_tables").num.toInt).sorted.toList, List(4, 8, 16, 32))
        lsh.foreach { row =>
          val tp = row("true_positives").num
          assertEquals(row("pairs").num, tp + row("false_positives").num)
          assertEquals(tp + row("false_negatives").num, count.toDouble)
          assertEquals(row("recall").num, tp / count)
          assertEquals(row("precision").num, tp / row("pairs").num)
        }
      }
    }
  }
}
