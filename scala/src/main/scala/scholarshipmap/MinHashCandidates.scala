package scholarshipmap

import org.apache.spark.ml.feature.{CountVectorizer, MinHashLSH}
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions._

private[scholarshipmap] object MinHashCandidates {
  import Similarity.{Candidates, tokenSet}

  def candidateFrame(frame: DataFrame, numTables: Int, threshold: Double, seed: Long): Candidates = {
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
