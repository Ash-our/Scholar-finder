package scholarshipmap.collectors

import java.time.Instant
import java.util.Locale
import org.jsoup.nodes.Element
import scala.collection.mutable
import scala.util.Try
import scholarshipmap.Domain
import ujson.{Arr, Null, Obj}
import Json._
import Normalize._

private[collectors] trait FinderAdapter extends SourceAdapter {
  val finderBase = "https://scholarship-finder.fly.dev"

  private def finderFields(raw: String): Seq[String] =
    if (raw.trim.equalsIgnoreCase("any")) Seq("all") else fieldsIn(raw)
  private val finderClock = """(?i)(?:\d{1,2}:\d{2}(?::\d{2})?\s*(?:a\.?m\.?|p\.?m\.?)?|\d{1,2}\s*(?:a\.?m\.?|p\.?m\.?)|\bnoon\b|\bmidnight\b)""".r

  def parseFinderIndex(html: String, fetchedAt: Instant): Seq[Obj] = nodes(soup(html), "article.item").flatMap { item =>
    first(item, "h2 a[href]").flatMap { anchor =>
      "^/s/(\\d+)$".r.findFirstMatchIn(anchor.attr("href")).map { id =>
        val facts = factPairs(item); val providerText = text(item.selectFirst(".provider")); val split = providerText.lastIndexOf(" · ")
        val provider = if (split >= 0) providerText.take(split) else providerText; val location = if (split >= 0) providerText.drop(split + 3) else ""
        val record = merge(base("finder-" + id.group(1), "finder", id.group(1), anchor.text(), finderBase + anchor.attr("href"), fetchedAt), deadlineFields(facts.getOrElse("deadline", "")))
        record("provider") = provider; record("official_url") = opt(first(item, "a.official[href]").map(_.attr("href")))
        record("countries") = strings(countriesIn(location)); record("degrees") = strings(degreesIn(facts.getOrElse("level", "")))
        record("fields") = strings(finderFields(facts.getOrElse("fields of study", "")))
        record("funding") = fundingIn(facts.getOrElse("funding", "")); record("cycle") = opt(facts.get("application cycle").filter(_.nonEmpty))
        record("nationalities") = Arr(); record("eligibility_text") = facts.get("who may apply").filter(_.nonEmpty).map("Who may apply: " + _).getOrElse("")
        record("source_checked_at") = opt(parseDeadline(facts.getOrElse("last checked", ""))._1.map(_ + "T00:00:00Z"))
        Domain.scholarship(record)
      }
    }
  }
  // The index and detail are fetched independently. Keep contradictory dates visible for review.
  private def mergeFinderDeadline(record: Obj, detail: Element, facts: Map[String, String]): Unit = {
    val labels = Set("deadline", "application deadline")
    val rawDates = nodes(detail, "dt").filter(dt => labels(dt.text().trim.toLowerCase(Locale.ROOT)))
      .flatMap(dt => Option(dt.nextElementSibling()).filter(_.tagName() == "dd").map(_.text().trim)).filter(_.nonEmpty).distinct
    if (rawDates.isEmpty) return
    val indexText = str(record, "deadline_text")
    val missing = Set("", "unconfirmed", "deadline unconfirmed", "unknown", "not specified", "not stated", "not confirmed")
    val inputs = (Seq(indexText) ++ rawDates).filterNot(s => missing(s.trim.toLowerCase(Locale.ROOT))).distinct
    if (inputs.isEmpty) return
    val dates = inputs.map { value =>
      val parts = value.split("·", 2)
      // Finder appends a timezone after the dot. A second date is not a timezone.
      if (parts.length == 2 && parts(1).exists(_.isDigit) && !parts(1).trim.matches("(?i)(?:UTC|GMT)\\s*[+-](?:0?\\d|1[0-4])(?::?[0-5]\\d)?"))
        (None, "unknown")
      else parseDeadline(value)
    }
    val dateTexts = inputs.map(_.takeWhile(_ != '·').trim)
    val clocks = dateTexts.flatMap(value => finderClock.findFirstIn(value).map(_.trim.toLowerCase(Locale.ROOT))).distinct
    val explicitInstants = dateTexts.flatMap(value => Try(java.time.OffsetDateTime.parse(value)).toOption)
    val agreed = dates.distinct.size == 1 && dates.head._1.nonEmpty && clocks.size <= 1 &&
      explicitInstants.map(_.toInstant).distinct.size <= 1
    val rawZone = facts.get("deadline timezone").map(_.trim).filter(_.nonEmpty)
    val displayed = if (agreed) inputs.filterNot(s => inputs.exists(_.startsWith(s + " · "))) else inputs
    val display = displayed.mkString(" | ")
    record("deadline_text") = rawZone.filterNot(zone => display.contains(zone)).fold(display)(zone => s"$display · $zone")
    record("deadline") = opt(if (agreed) explicitInstants.headOption.map(_.toString).orElse(dates.head._1) else None)
    record("deadline_confidence") = if (agreed || inputs.size == 1) dates.head._2 else "unknown"
  }

  def enrichFinderDetail(record: Obj, html: String): Obj = {
    val parsed = soup(html); val main = first(parsed, "article.detail-card").getOrElse(parsed); val facts = factPairs(main)
    val eligibility = text(main.selectFirst("section.action-panel")); val (minimum, scale) = extractGpa(eligibility); val result = copy(record)
    if (facts.get("application cycle").filter(_.nonEmpty).exists(cycle => record("cycle").strOpt.exists(_ != cycle))) return record
    if (result("official_url") == Null) {
      // The lite index can omit the direct application link shown on the matching detail page.
      val links = nodes(main, "a[href]").filter(_.text().trim.equalsIgnoreCase("Open the official application page"))
        .map(_.attr("href").trim).distinct.filter { link =>
          Try(PublicClient.requestUri(link)).toOption.exists { uri =>
            uri.getScheme == "https" && uri.getUserInfo == null && Option(uri.getHost).exists { host =>
              !Set("scholarship-finder.fly.dev", "www.google.com", "google.com")(host.toLowerCase(Locale.ROOT))
            }
          }
        }
      if (links.size == 1) result("official_url") = links.head
    }
    mergeFinderDeadline(result, main, facts)
    facts.get("fields of study").filter(_.nonEmpty).foreach(v => result("fields") = strings(finderFields(v)))
    result("description") = facts.getOrElse("funding details", "").take(1500)
    result("eligibility_text") = (str(record, "eligibility_text") + "\n" + eligibility).trim.take(3000)
    result("minimum_gpa") = minimum.map(ujson.Num(_)).getOrElse(Null); result("gpa_scale") = scale.map(ujson.Num(_)).getOrElse(Null)
    facts.get("host institution").filter(_.nonEmpty).foreach(v => result("provider") = v)
    facts.get("host country").filter(_.nonEmpty).foreach(v => result("countries") = strings(countriesIn(v)))
    facts.get("level of study").filter(_.nonEmpty).foreach(v => result("degrees") = strings(degreesIn(v)))
    if (eligibility.nonEmpty) result("extra_requirements") = strings(Seq("راجع متطلبات اللغة والمؤهل والشروط الأخرى في صفحة المنحة"))
    Domain.scholarship(result)
  }
  protected def collectFinder(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val results = mutable.ArrayBuffer.empty[Obj]; val visited = mutable.Set.empty[String]; var url = finderBase + "/lite"
    while (url.nonEmpty && results.size < limit && !visited(url)) {
      visited += url; val html = client.get(url); val parsed = soup(html)
      val arabic = attempt("Arabic titles", onError) {
        nodes(soup(client.get(url.replace(finderBase + "/lite", finderBase + "/ar/lite"))), "article.item h2 a[href]").flatMap(a => "/s/(\\d+)".r.findFirstMatchIn(a.attr("href")).map(m => m.group(1) -> a.text())).toMap
      }.getOrElse(Map.empty[String, String])
      parseFinderIndex(html, fetchedAt).take(limit - results.size).foreach { record =>
        val detailed = attempt(str(record, "source_url"), onError)(enrichFinderDetail(record, client.get(str(record, "source_url")))).getOrElse(record)
        arabic.get(str(record, "source_record_id")).foreach(v => detailed("title_ar") = v); results += detailed
      }
      url = nodes(parsed, "a[href]").find(_.text().trim == "Next").map(a => absolute(finderBase, a.attr("href"))).getOrElse("")
    }
    results.toSeq
  }
}
