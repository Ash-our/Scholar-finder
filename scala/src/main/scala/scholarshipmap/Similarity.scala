package scholarshipmap

import java.net.{URI, URLDecoder, URLEncoder}
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.regex.Pattern
import org.apache.spark.ml.feature.{CountVectorizer, MinHashLSH}
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions._

object Similarity {
  private val wordPattern = Pattern.compile("[\\p{L}\\p{N}]+")
  private def fold(text: String): String = text.toLowerCase(Locale.ROOT).replace("ß", "ss").replace("ς", "σ")

  def tokenSet(text: String): Set[String] = {
    val matcher = wordPattern.matcher(fold(Option(text).getOrElse("")))
    val words = Vector.newBuilder[String]
    while (matcher.find()) if (matcher.group().codePointCount(0, matcher.group().length) > 1) words += matcher.group()
    val values = words.result()
    if (values.size > 1) values.sliding(2).map(_.mkString(" ")).toSet else values.toSet
  }

  def jaccard(left: Set[String], right: Set[String]): Double = {
    val union = left union right
    if (union.isEmpty) 0.0 else (left intersect right).size.toDouble / union.size
  }

  def officialIdentity(url: Option[String]): Option[String] = url.filter(_.nonEmpty).flatMap { value =>
    try {
      val parts = new URI(value)
      if (Option(parts.getPath).forall(_.forall(_ == '/'))) None
      else {
        val query = Option(parts.getRawQuery).toSeq.flatMap(_.split("&")).filter(_.nonEmpty).map { pair =>
          val bits = pair.split("=", 2)
          URLDecoder.decode(bits(0), StandardCharsets.UTF_8) -> URLDecoder.decode(bits.lift(1).getOrElse(""), StandardCharsets.UTF_8)
        }.filterNot(_._1.toLowerCase(Locale.ROOT).startsWith("utm_")).sortBy(identity)
        val encoded = query.map { case (key, v) =>
          s"${URLEncoder.encode(key, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}"
        }.mkString("&")
        Some(Option(parts.getScheme).getOrElse("").toLowerCase(Locale.ROOT) + "://" +
          Option(parts.getRawAuthority).getOrElse("").toLowerCase(Locale.ROOT) + parts.getRawPath.reverse.dropWhile(_ == '/').reverse +
          (if (encoded.isEmpty) "" else "?" + encoded))
      }
    } catch { case _: IllegalArgumentException | _: java.net.URISyntaxException => None }
  }

  private def optional(record: ujson.Obj, key: String): Option[String] = record.obj.get(key).filter(_ != ujson.Null).map(_.str)
  def safeToMerge(left: ujson.Obj, right: ujson.Obj): Boolean = {
    val url = officialIdentity(optional(left, "official_url"))
    url.nonEmpty && url == officialIdentity(optional(right, "official_url")) &&
      optional(left, "cycle").exists(_.nonEmpty) && optional(left, "cycle") == optional(right, "cycle") &&
      fold(optional(left, "title").getOrElse("").trim) == fold(optional(right, "title").getOrElse("").trim)
  }

  def exactPairs(features: Map[String, Set[String]], threshold: Double): Set[(String, String)] = {
    require(threshold > 0 && threshold <= 1, "Similarity threshold must be in (0, 1]")
    val keys = features.keys.toVector.sorted
    (for {
      i <- keys.indices.iterator
      j <- (i + 1 until keys.size).iterator
      if jaccard(features(keys(i)), features(keys(j))) >= threshold
    } yield keys(i) -> keys(j)).toSet
  }

  final case class Candidates(pairs: Option[DataFrame], cached: Option[DataFrame], parameters: ujson.Obj)

  def candidateFrame(frame: DataFrame, numTables: Int = 8, threshold: Double = 0.65, seed: Long = 17L): Candidates = {
    require(threshold > 0 && threshold <= 1 && numTables >= 1 && numTables <= 128, "Invalid LSH parameters")
    val tokenize = udf((text: String) => tokenSet(text).toSeq.sorted)
    val prepared = frame.withColumn("tokens", tokenize(concat_ws(" ", col("title"), col("provider"), col("description"))))
      .filter(size(col("tokens")) > 0)
    val count = prepared.count()
    val params = ujson.Obj("records" -> ujson.Num(count.toDouble), "vocabulary_size" -> 0,
      "num_hash_tables" -> numTables, "seed" -> ujson.Num(seed.toDouble), "similarity_threshold" -> threshold)
    if (count == 0) return Candidates(None, None, params)
    val vectorizer = new CountVectorizer().setInputCol("tokens").setOutputCol("features")
      .setBinary(true).setMinDF(1.0).setVocabSize(1 << 20).fit(prepared)
    params("vocabulary_size") = vectorizer.vocabulary.length
    val features = vectorizer.transform(prepared)
    val model = new MinHashLSH().setInputCol("features").setOutputCol("hashes")
      .setNumHashTables(numTables).setSeed(seed).fit(features)
    val hashed = model.transform(features).cache()
    try {
      hashed.count()
      val joined = model.approxSimilarityJoin(hashed, hashed, Math.nextUp(1.0 - threshold), "feature_distance")
      val pairs = joined.filter(col("datasetA.id") < col("datasetB.id")).select(
        col("datasetA.id").alias("left_id"), col("datasetB.id").alias("right_id"),
        col("datasetA.tokens").alias("left_tokens"), col("datasetB.tokens").alias("right_tokens"),
        col("datasetA.title").alias("left_title"), col("datasetB.title").alias("right_title"),
        col("datasetA.official_url").alias("left_url"), col("datasetB.official_url").alias("right_url"),
        col("datasetA.cycle").alias("left_cycle"), col("datasetB.cycle").alias("right_cycle"))
        .withColumn("jaccard", size(array_intersect(col("left_tokens"), col("right_tokens"))).cast("double") /
          size(array_union(col("left_tokens"), col("right_tokens"))))
        .filter(col("jaccard") >= threshold)
      Candidates(Some(pairs), Some(hashed), params)
    } catch { case error: Throwable => hashed.unpersist(); throw error }
  }
}
