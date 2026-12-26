package scholarshipmap.collectors

import java.net.URI
import java.time.Instant
import java.util.Locale
import org.jsoup.nodes.Document
import scala.util.Try
import scholarshipmap.Domain
import ujson.{Null, Obj, Value}
import Json._
import Normalize._

private[collectors] trait ScholarPalAdapter extends SourceAdapter {
  val scholarpalBase = "https://scholarpal.io"

  private def structured(parsed: Document): Seq[Value] = nodes(parsed, "script[type=application/ld+json]").flatMap(node => Try(ujson.read(node.data())).toOption.toSeq.flatMap(v => v.arrOpt.map(_.toSeq).getOrElse(Seq(v)))).filter(_.objOpt.nonEmpty)
  def parseScholarpalIndex(html: String): Seq[String] = structured(soup(html)).filter(v => str(v, "@type") == "CollectionPage").flatMap(v => arr(v, "itemListElement")).map(v => str(v, "url")).filter(url => Try(PublicClient.requestUri(url)).toOption.exists(u => u.getHost == "scholarpal.io" && Option(u.getPath).exists(_.startsWith("/scholarships/")))).distinct
  def parseScholarpalDetail(html: String, url: String, fetchedAt: Instant): Obj = {
    val parsed = soup(html); val programme = structured(parsed).find(v => str(v, "@type") == "EducationalOccupationalProgram").getOrElse(throw new IllegalArgumentException("No public scholarship structured data"))
    def fact(label: String): String = nodes(parsed, "p").find(_.text().trim == label).flatMap(n => Option(n.nextElementSibling()).filter(_.tagName() == "p")).map(_.text()).getOrElse("")
    val deadline = first(parsed, "[data-testid=detail-deadline]")
    val state = deadline.map(_.attr("data-deadline-state")).getOrElse("")
    // The nested provenance badge contains a second date (when the page was checked).
    val raw = deadline.map(_.ownText().trim).getOrElse("")
    val cutoff = state match {
      case "dated" => raw.replaceFirst("(?i)^Closes\\s+", "")
      case "closed_next" => raw.takeWhile(_ != '.').replaceFirst("(?i)^Closed\\s+", "")
      case "unconfirmed" | "rolling" | "open_no_deadline" | "estimated" => ""
      case _ => raw
    }
    val official = nodes(parsed, "main a[href]").find { a =>
      val href = Try(URI.create(absolute(scholarpalBase, a.attr("href")))).toOption
      Set("apply on official website", "visit official website", "official scholarship page", "apply on official site", "apply on the official site", "apply now")(a.text().trim.toLowerCase(Locale.ROOT)) && href.exists(u => u.getScheme == "https" && u.getUserInfo == null && u.getHost != null && !Set("scholarpal.io", "www.scholarpal.io", "www.google.com", "google.com")(u.getHost.toLowerCase(Locale.ROOT)))
    }
    val slug = URI.create(url).getPath.stripSuffix("/").split("/").last
    val record = merge(base("scholarpal-" + sha256(slug).take(24), "scholarpal", slug.take(150), str(programme, "name", text(parsed.selectFirst("h1"))), url, fetchedAt), deadlineFields(cutoff))
    record("deadline_text") = raw
    if (state == "estimated") record("deadline_confidence") = "estimated"
    if (state == "closed_next") record("reported_status") = "closed"
    val institution = text(parsed.selectFirst("[data-testid=detail-institution]"))
    record("provider") = if (institution.nonEmpty) institution else
      programme.obj.get("provider").flatMap(_.objOpt).flatMap(_.get("name")).flatMap(_.strOpt).getOrElse("")
    record("official_url") = opt(official.map(a => absolute(scholarpalBase, a.attr("href"))))
    record("countries") = strings(countriesIn(fact("Country"))); record("degrees") = strings(degreesIn(str(programme, "occupationalCategory")))
    record("funding") = fundingIn(programme.obj.get("offers").map(v => str(v, "description")).getOrElse("")); record("description") = str(programme, "description").take(900); record("eligibility_text") = str(programme, "description").take(1500)
    record("extra_requirements") = strings(Seq("راجع شروط الجنسية والإقامة واللغة والدورة في المصدر الرسمي"))
    Domain.scholarship(record)
  }
  protected def collectScholarpal(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val urls = Seq("/scholarships-for-palestinians", "/scholarships/fully-funded", "/scholarships/deadlines/next-30-days").flatMap(path => attempt(scholarpalBase + path, onError)(parseScholarpalIndex(client.get(scholarpalBase + path))).getOrElse(Seq.empty)).distinct
    urls.take(limit).flatMap(url => attempt(url, onError)(parseScholarpalDetail(client.get(url), url, fetchedAt)))
  }
}
