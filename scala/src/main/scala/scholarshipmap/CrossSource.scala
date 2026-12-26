package scholarshipmap

import java.net.URI
import java.util.Locale
import scala.util.Try

/** Review evidence only. A candidate never changes a listing, its status or its identity. */
private[scholarshipmap] object CrossSource {
  final case class Listing(id: String, source_id: String, title: String, provider: String,
    official_url: String, cycle: String, deadline: String, degrees: Seq[String])

  final case class Pair(left_id: String, right_id: String, left_source: String, right_source: String,
    reason: String, cycle: String, deadline: String, left_title: String, right_title: String)

  private val word = "[\\p{L}\\p{N}]+".r
  private val year = "\\b(?:19|20)[0-9]{2}\\b".r
  private val generic = Set("the", "and", "of", "for", "in", "at", "to", "by", "about", "a", "an", "s",
    "scholarship", "scholarships", "award", "awards", "university", "students", "student", "international",
    "program", "programme", "fellowships", "fellowship", "erasmus", "mundus", "joint", "intake",
    "bachelor", "master", "masters", "phd", "doctoral", "graduate", "undergraduate", "postgraduate",
    "منحة", "منح", "دراسية", "جامعة")
  private val weak = Set("merit", "excellence")
  private val terms = Set("fall", "spring", "summer", "winter")
  private val months = java.time.Month.values().map(_.name().toLowerCase(Locale.ROOT)).toSet
  private def words(text: String): Set[String] =
    word.findAllIn(text.toLowerCase(Locale.ROOT)).filter(_.exists(_.isLetter)).toSet -- generic

  // Keep call-specific queries and hash routes. A home page is never a call URL.
  private def page(url: String): Option[URI] = Try(new URI(url.trim)).toOption.filter { uri =>
    Set("https", "http").contains(Option(uri.getScheme).getOrElse("").toLowerCase(Locale.ROOT)) &&
      uri.getHost != null && uri.getUserInfo == null
  }

  final case class Prepared(row: Listing, name: Set[String], provider: Set[String], host: String,
    path: String, url: Option[String], cycleYear: Option[String], term: Set[String], month: Set[String],
    titleYear: Option[String], day: Option[String]) {
    // Each rule has a corresponding lookup key. No catalogue-wide pair enumeration.
    val keys: Set[String] = {
      val providerKeys = if (provider.isEmpty) Set.empty[String]
        else (cycleYear.toSet ++ day).map(date => s"provider:$date:" + provider.toSeq.sorted.mkString(" "))
      providerKeys ++ url.map("url:" + _) ++ day.filter(_ => host.nonEmpty).map(d => s"day:$host:$d")
    }
  }

  def prepare(row: Listing): Prepared = {
    val uri = page(row.official_url)
    val host = uri.map { u =>
      val port = if (u.getPort == -1 || u.getPort == u.toURL.getDefaultPort) "" else ":" + u.getPort
      u.getHost.toLowerCase(Locale.ROOT).stripPrefix("www.") + port
    }.getOrElse("")
    val path = uri.map(_.getRawPath.reverse.dropWhile(_ == '/').reverse).getOrElse("")
    val url = uri.flatMap { u =>
      Similarity.officialIdentity(Some(u.toString)).map { canonical =>
        val query = Option(new URI(canonical).getRawQuery).map("?" + _).getOrElse("")
        val fragment = Option(u.getRawFragment).filter(_.nonEmpty).map("#" + _).getOrElse("")
        host + path + query + fragment
      }
    }
    val cycle = words(row.cycle.replaceAll("(?i)autumn", "fall"))
    val day = Option(row.deadline.take(10)).filter(_.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
    Prepared(row, words(row.title), words(row.provider), host, path, url, year.findFirstIn(row.cycle),
      cycle intersect terms, cycle intersect months, year.findFirstIn(row.title), day)
  }

  private def conflict(a: Option[String], b: Option[String]): Boolean = a.isDefined && b.isDefined && a != b
  private def disjoint(a: Set[String], b: Set[String]): Boolean = a.nonEmpty && b.nonEmpty && (a intersect b).isEmpty

  def candidate(a: Prepared, b: Prepared): Option[Pair] = {
    if (a.row.id > b.row.id) return candidate(b, a)
    if (a.row.id == b.row.id || a.row.source_id.isBlank || b.row.source_id.isBlank || a.row.source_id == b.row.source_id ||
        conflict(a.cycleYear, b.cycleYear) || conflict(a.titleYear, b.titleYear) || disjoint(a.term, b.term) ||
        disjoint(a.month, b.month) ||
        conflict(a.day.map(_.take(4)), b.day.map(_.take(4))) ||
        disjoint(a.row.degrees.toSet, b.row.degrees.toSet)) return None

    val common = (a.name intersect b.name) -- weak
    val institution = a.provider intersect b.provider
    // If both titles name an award beyond the institution, that name must overlap too.
    val named = !a.name.subsetOf(institution) && !b.name.subsetOf(institution)
    if (common.isEmpty || (named && common.subsetOf(institution))) return None
    val samePage = a.url.nonEmpty && a.url == b.url
    val sameHost = a.host.nonEmpty && a.host == b.host
    if (sameHost && a.path == b.path && !samePage) return None

    val sameYear = a.cycleYear.nonEmpty && a.cycleYear == b.cycleYear
    val sameDay = a.day.nonEmpty && a.day == b.day
    val sameProvider = a.provider.nonEmpty && a.provider == b.provider
    val strongTitle = common.size >= 2 && Similarity.jaccard(a.name, b.name) >= 0.75
    val contained = a.name.subsetOf(b.name) || b.name.subsetOf(a.name)
    // A site root can corroborate a multi-word name and date, never an award link.
    val bothPaths = a.path.nonEmpty && b.path.nonEmpty
    val nameOnSite = common.size >= 3 && common.size * 2 >= math.min(a.name.size, b.name.size)
    val providerMatch = (strongTitle && (sameYear || sameDay)) || (sameDay && contained && common.size >= 3)
    val siteMatch = nameOnSite || (bothPaths && contained && (common.size >= 2 || institution.nonEmpty))
    val reason =
      if (samePage) Some("official_url")
      else if (sameProvider && providerMatch)
        Some("title_provider")
      else if (sameHost && sameDay && siteMatch)
        Some("title_host_deadline")
      else None
    reason.map(r => Pair(a.row.id, b.row.id, a.row.source_id, b.row.source_id, r,
      if (sameYear) "same_year" else "unknown",
      if (sameDay) "same_day" else if (conflict(a.day, b.day)) "different_days" else "unknown",
      a.row.title, b.row.title))
  }
}
