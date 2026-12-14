package scholarshipmap.collectors

import java.time.Instant
import java.util.Locale
import scala.collection.mutable
import scholarshipmap.Domain
import ujson.Obj
import Json._
import Normalize._

private[collectors] trait IefaAdapter extends SourceAdapter {
  val iefaBase = "https://www.iefa.org"

  def parseIefaDetail(html: String, url: String, fetchedAt: Instant): Obj = {
    val parsed = soup(html); val title = first(parsed, "h1").getOrElse(throw new IllegalArgumentException("Award page has no title"))
    val facts = nodes(parsed, "tr").flatMap(tr => for (th <- first(tr, "th"); td <- first(tr, "td")) yield th.text().toLowerCase(Locale.ROOT) -> td.text()).toMap
    val rawDeadline = nodes(parsed, ".box-content").find(box => text(box.selectFirst("h4")).toLowerCase(Locale.ROOT).contains("deadline")).map(box => text(box.selectFirst("p"))).getOrElse("")
    val description = nodes(parsed, "section.section-content .description").map(_.text()).mkString("\n"); val nationality = facts.getOrElse("nationality required", "")
    val key = "/scholarships/(\\d+)".r.findFirstMatchIn(url).map(_.group(1)).getOrElse(throw new IllegalArgumentException("Award URL has no identity"))
    val record = merge(base("iefa-" + key, "iefa", key, title.text(), url, fetchedAt), deadlineFields(rawDeadline))
    record("provider") = text(parsed.selectFirst(".award-description p")).stripPrefix("Sponsor:").trim
    record("official_url") = opt(first(parsed, ".award-menu-items a[href^='https://']").map(_.attr("href")))
    record("countries") = strings(countriesIn(facts.getOrElse("host countries", ""))); record("nationalities") = strings(if (nationality.equalsIgnoreCase("unrestricted")) Seq("*") else countriesIn(nationality))
    record("degrees") = strings(degreesIn(title.text())); record("fields") = strings(fieldsIn(text(parsed.selectFirst("#award-fieldofstudy"))))
    record("description") = description.take(1000); record("eligibility_text") = description.take(3000)
    record("extra_requirements") = strings(if (description.nonEmpty) Seq("تحقق من متطلبات الإقامة والقبول والشروط المذكورة في المصدر") else Seq.empty)
    Domain.scholarship(record)
  }
  protected def collectIefa(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val results = mutable.ArrayBuffer.empty[Obj]; val pages = mutable.Set.empty[String]; val awards = mutable.Set.empty[String]; var url = iefaBase + "/scholarships"
    while (url.nonEmpty && !pages(url) && results.size < limit) {
      pages += url; val parsed = soup(client.get(url))
      nodes(parsed, "a[href]").map(_.attr("href")).filter(h => "^/scholarships/\\d+/".r.findFirstIn(h).nonEmpty).map(absolute(iefaBase, _)).distinct.foreach { detail =>
        if (!awards(detail) && results.size < limit) { awards += detail; attempt(detail, onError)(parseIefaDetail(client.get(detail), detail, fetchedAt)).foreach(results += _) }
      }
      url = first(parsed, "li.pager-next:not(.disabled) a[href], li.next:not(.disabled) a[href]").map(a => absolute(iefaBase, a.attr("href"))).getOrElse("")
    }
    results.toSeq
  }
}
