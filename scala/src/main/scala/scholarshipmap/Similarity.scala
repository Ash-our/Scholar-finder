package scholarshipmap

import java.net.{URI, URLDecoder, URLEncoder}
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.regex.Pattern
import org.apache.spark.sql.DataFrame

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

  def candidateFrame(frame: DataFrame, numTables: Int = 8, threshold: Double = 0.65, seed: Long = 17L): Candidates =
    MinHashCandidates.candidateFrame(frame, numTables, threshold, seed)
}
