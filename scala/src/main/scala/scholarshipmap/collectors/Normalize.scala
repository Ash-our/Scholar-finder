package scholarshipmap.collectors

import java.time.{LocalDate, LocalDateTime, OffsetDateTime}
import java.time.format.{DateTimeFormatter, ResolverStyle}
import java.util.Locale
import org.jsoup.nodes.Element
import scala.jdk.CollectionConverters._
import scala.util.Try
import ujson.{Arr, Null, Obj, Str, Value}

object Json {
  def copy(value: Obj): Obj = ujson.read(ujson.write(value)).obj match { case values => Obj.from(values) }
  def str(value: Value, key: String, default: String = ""): String = value.objOpt.flatMap(_.get(key)).filter(_ != Null).map(_.str).getOrElse(default)
  def arr(value: Value, key: String): Seq[Value] = value.objOpt.flatMap(_.get(key)).flatMap(_.arrOpt).map(_.toSeq).getOrElse(Seq.empty)
  def strings(values: Iterable[String]): Arr = Arr.from(values.map(Str(_)))
  def opt(value: Option[String]): Value = value.map(Str(_)).getOrElse(Null)
  def merge(value: Obj, updates: Value): Obj = { val result = copy(value); updates.obj.foreach { case (k, v) => result(k) = v }; result }
  def text(node: Element): String = Option(node).map(_.text().trim).getOrElse("")
  def sha256(value: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)).map(b => f"${b & 0xff}%02x").mkString
}

object Normalize {
  private val aliases = Map("Palestine" -> "PS", "Palestinian" -> "PS", "Occupied Palestinian Territory" -> "PS", "Palestinian Territories" -> "PS", "United States" -> "US", "United States of America" -> "US", "USA" -> "US", "UK" -> "GB", "United Kingdom" -> "GB", "South Korea" -> "KR", "Korea, Republic of" -> "KR", "North Korea" -> "KP", "Russia" -> "RU", "Russian Federation" -> "RU", "Turkey" -> "TR", "Türkiye" -> "TR", "Iran" -> "IR", "Syria" -> "SY", "Vietnam" -> "VN", "Viet Nam" -> "VN", "Taiwan" -> "TW", "Czech Republic" -> "CZ", "Czechia" -> "CZ", "Tanzania" -> "TZ", "Bolivia" -> "BO", "Venezuela" -> "VE", "Moldova" -> "MD")
  private val countryNames = (Locale.getISOCountries.toSeq.map(code => new Locale("", code).getDisplayCountry(Locale.ENGLISH) -> code).toMap ++ aliases ++ Map("Hong Kong" -> "HK", "Macao" -> "MO", "Macau" -> "MO", "Côte d'Ivoire" -> "CI", "Ivory Coast" -> "CI", "Laos" -> "LA", "Lao People's Democratic Republic" -> "LA", "Brunei" -> "BN", "Brunei Darussalam" -> "BN", "Cape Verde" -> "CV", "Cabo Verde" -> "CV", "Swaziland" -> "SZ", "Eswatini" -> "SZ", "Republic of Korea" -> "KR", "Republic of Ireland" -> "IE", "Democratic Republic of the Congo" -> "CD", "Congo, The Democratic Republic of the" -> "CD", "Congo" -> "CG")).toSeq.sortBy(-_._1.length)
  def countriesIn(text: String): Seq[String] = {
    val occupied = scala.collection.mutable.ArrayBuffer.empty[(Int, Int)]
    val found = scala.collection.mutable.Set.empty[String]
    countryNames.foreach { case (name, code) =>
      ("(?iu)(?<![\\p{L}\\p{N}_])" + java.util.regex.Pattern.quote(name) + "(?![\\p{L}\\p{N}_])").r.findAllMatchIn(text).foreach { m =>
        if (!occupied.exists { case (start, end) => m.start < end && m.end > start }) { found += code; occupied += ((m.start, m.end)) }
      }
    }
    found.toSeq.sorted
  }
  def degreesIn(input: String): Seq[String] = {
    val text = input.replaceAll("(?i)\\bpost[\\s-]*doctoral\\b", "postdoc")
    Seq("bachelor" -> "undergraduate|bachelor|associate", "master" -> "master|\\bmba\\b|\\bmsc\\b", "phd" -> "\\bph\\.?d\\b|\\bdoctoral\\b|\\bdoctorate\\b", "postdoc" -> "\\bpostdoc\\b|post-doc", "research" -> "research fellowship").collect { case (k, p) if ("(?i)" + p).r.findFirstIn(text).nonEmpty => k }
  }
  private val fieldWords = Seq("computer_science" -> Seq("computer science", "computing", "informatics", "data science", "software"), "technology" -> Seq("technology", "technologies"), "engineering" -> Seq("engineering", "engineer"), "business" -> Seq("business", "management", "mba", "finance"), "medicine" -> Seq("medicine", "medical", "health", "dentistry", "nursing", "pharmacy"), "natural_sciences" -> Seq("biology", "physics", "chemistry", "mathematics", "natural sciences"), "social_sciences" -> Seq("social sciences", "global studies", "african studies", "politics", "economics"), "arts" -> Seq("arts", "humanities", "history", "literature", "design"), "law" -> Seq("law", "legal"), "education" -> Seq("education", "teaching"), "agriculture" -> Seq("agriculture", "agricultural", "forestry"))
  def fieldsIn(text: String): Seq[String] = if (Set("unrestricted", "all", "all disciplines", "all subjects")(text.trim.toLowerCase(Locale.ROOT))) Seq("all") else fieldWords.collect { case (field, words) if words.exists(w => ("(?i)\\b" + java.util.regex.Pattern.quote(w) + "\\b").r.findFirstIn(text).nonEmpty) => field }
  def fundingIn(input: String): String = { val text = input.toLowerCase(Locale.ROOT); if (text.contains("fully funded") || text.contains("full funding")) "full" else if (text.contains("partial")) "partial" else if (text.contains("tuition")) "tuition" else if (text.contains("stipend")) "stipend" else "unknown" }
  private val dateFormats = Seq("uuuu-MM-dd", "uuuu/M/d", "M/d/uuuu", "d/M/uuuu", "d MMM uuuu", "d MMMM uuuu", "MMM d uuuu", "MMMM d uuuu", "d-MMM-uuuu", "d-MMMM-uuuu")
  def parseDeadline(input: String): (Option[String], String) = {
    val text = input.trim
    if (text.isEmpty || Set("not specified", "not confirmed", "unknown", "not stated")(text.toLowerCase(Locale.ROOT))) return (None, "unknown")
    if ("(?i)estimat|usually|approximately".r.findFirstIn(text).nonEmpty) return (None, "estimated")
    if ("\\b(?:19|20)\\d{2}\\b".r.findFirstIn(text).isEmpty) return (None, if (text.exists(_.isDigit)) "recurring" else "unknown")
    val rawClean = text.split("·", 2).head.trim.replaceAll("(?i)(\\d)(st|nd|rd|th)\\b", "$1").replaceAll("[,.]$", "").replaceAll("\\s+", " ")
    val zone = "(?:[A-Z]{2,6}|UTC[+-]\\d{1,2}(?::?\\d{2})?|GMT[+-]\\d{1,2}(?::?\\d{2})?)"
    val dateWithTime = ("(?iu)^(.+?\\b(?:19|20)\\d{2})[,.]?\\s+(?:at\\s+)?(?:\\d{1,2}(?::\\d{2})?\\s*(?:a\\.?m\\.?|p\\.?m\\.?)?|noon|midnight)(?:\\s+" + zone + "|\\s+\\(" + zone + "\\))?$").r
    val clean = dateWithTime.findFirstMatchIn(rawClean).map(_.group(1)).getOrElse(rawClean).replace(",", "").replaceAll("\\s+", " ")
    val iso = Try(LocalDate.parse(clean, DateTimeFormatter.ISO_LOCAL_DATE)).toOption.orElse(Try(OffsetDateTime.parse(clean).toLocalDate).toOption).orElse(Try(LocalDateTime.parse(clean).toLocalDate).toOption)
    val parsed = iso.orElse(dateFormats.iterator.flatMap(pattern => Try(LocalDate.parse(clean, DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT))).toOption).take(1).toSeq.headOption)
    (parsed.map(_.toString), if (parsed.nonEmpty) "confirmed" else "unknown")
  }
  def extractGpa(text: String): (Option[Double], Option[Double]) = {
    val pattern = "(?i)(?:minimum\\s+)?c?gpa\\s*(?:of\\s*)?([0-9.]+)\\s*(?:on\\s*(?:a\\s*)?|/)\\s*([0-9.]+)\\s*(?:scale)?".r
    pattern.findFirstMatchIn(text).flatMap(m => Try((m.group(1).toDouble, m.group(2).toDouble)).toOption).filter { case (v, s) => v >= 0 && s > 0 && v <= s } match { case Some((v, s)) => (Some(v), Some(s)); case None => (None, None) }
  }
  def factPairs(element: Element): Map[String, String] = element.select("dt").asScala.flatMap { dt => Option(dt.nextElementSibling()).filter(_.tagName() == "dd").map(dd => dt.text().toLowerCase(Locale.ROOT) -> dd.text()) }.toMap
}
