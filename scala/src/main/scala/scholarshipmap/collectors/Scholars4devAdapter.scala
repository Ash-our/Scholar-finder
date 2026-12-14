package scholarshipmap.collectors

import java.net.URI
import java.time.Instant
import java.util.Locale
import org.jsoup.nodes.Element
import scala.collection.mutable
import scala.jdk.CollectionConverters._
import scala.util.Try
import scholarshipmap.Domain
import ujson.Obj
import Json._
import Normalize._

private[collectors] trait Scholars4devAdapter extends SourceAdapter {
  val scholars4devBase = "https://www.scholars4dev.com"

  private val labels = Set("brief description", "host institution(s)", "level/field(s) of study", "number of awards", "target group", "scholarship value/inclusions/duration", "scholarship value/duration", "scholarship value/inclusions", "eligibility", "application instructions", "website")
  def scholars4devSections(article: Element): Map[String, String] = {
    val result = mutable.LinkedHashMap.empty[String, Vector[String]]; var label = ""
    article.children().asScala.foreach { node => val value = node.text(); val candidate = value.stripSuffix(":").trim.toLowerCase(Locale.ROOT)
      if (labels(candidate)) { label = candidate; result.getOrElseUpdate(label, Vector.empty) }
      else if (label.nonEmpty && value.nonEmpty) result(label) = result(label) :+ value
    }; result.map { case (k, v) => k -> v.mkString(" ") }.toMap
  }
  def parseScholars4devDetail(html: String, url: String, fetchedAt: Instant): Obj = {
    val parsed = soup(html); val title = first(parsed, ".band-in h1").orElse(first(parsed, "h1")).getOrElse(throw new IllegalArgumentException("No individual scholarship title"))
    val article = first(parsed, "main article.entry-scholarship").getOrElse(throw new IllegalArgumentException("No individual scholarship article"))
    val facts = nodes(parsed, "dl.facts>div").flatMap(div => for (dt <- first(div, "dt"); dd <- first(div, "dd")) yield dt.text().toLowerCase(Locale.ROOT) -> dd.text()).toMap
    val sections = scholars4devSections(article); val raw = facts.get("deadline").orElse(facts.get("annual deadline")).getOrElse("")
    val dates = "\\b\\d{1,2}\\s+[A-Za-z]{3,9}\\s+20\\d{2}\\b".r.findAllIn(raw).toSeq
    val instructions = sections.getOrElse("application instructions", ""); val degrees = degreesIn(facts.getOrElse("degree", "").replace('’', '\''))
    val ambiguous = "(?i)scholarship deadline.{0,50}(?:not |not yet |unannounced)".r.findFirstIn(instructions).nonEmpty || degrees.size > 1 || dates.size > 1
    val (deadline, confidence) = if (ambiguous) (None, "unknown") else parseDeadline(if (dates.size == 1) dates.head else raw)
    val links = nodes(article, "p").filter(_.text().toLowerCase(Locale.ROOT).startsWith("official scholarship website")).flatMap(p => nodes(p, "a[href]")).map(_.attr("href")).filter(h => Try(URI.create(h)).toOption.exists(u => u.getScheme == "https" && !Option(u.getHost).getOrElse("").contains("scholars4dev.com"))).distinct
    val fundingText = sections.toSeq.filter(_._1.startsWith("scholarship value")).map(_._2).mkString(" ")
    val funding = if ("(?i)full scholarships?.{0,30}cover.{0,50}tuition.{0,50}living".r.findFirstIn(fundingText).nonEmpty) "full" else if ("(?i)tuition.{0,25}(?:not included|not covered)|(?:does not|not).{0,15}cover.{0,20}tuition".r.findFirstIn(fundingText).nonEmpty) "partial" else fundingIn(fundingText)
    val fieldsText = sections.getOrElse("level/field(s) of study", ""); val fields = if ("(?i)any subject|any field|all fields|all disciplines".r.findFirstIn(fieldsText).nonEmpty) Seq("all") else fieldsIn(fieldsText)
    val key = "\\bpost-(\\d+)\\b".r.findFirstMatchIn(article.className()).map(_.group(1)).getOrElse(sha256(url).take(24))
    val record = base("scholars4dev-" + key, "scholars4dev", key, title.text(), url, fetchedAt)
    record("provider") = facts.getOrElse("offered by", ""); record("official_url") = opt(if (links.size == 1) links.headOption else None); record("cycle") = opt(facts.get("course starts").filter(_.nonEmpty))
    record("countries") = strings(countriesIn(facts.getOrElse("study in", ""))); record("degrees") = strings(degrees); record("fields") = strings(fields); record("funding") = funding
    record("description") = (sections.getOrElse("brief description", "") + "\n" + fundingText).take(1000)
    record("eligibility_text") = (sections.getOrElse("target group", "") + "\n" + sections.getOrElse("eligibility", "") + "\n" + instructions).take(2800)
    record("extra_requirements") = strings(Seq("راجع مسار الدراسة وشروط الجنسية والإقامة ومواعيد القبول والمنحة في المصدر الرسمي")); record("deadline") = opt(deadline); record("deadline_confidence") = confidence
    record("deadline_text") = raw + (if (deadline.isEmpty) "؛ تفاصيل الموعد في تعليمات التقديم" else "")
    Domain.scholarship(record)
  }
  protected def collectScholars4dev(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val records = mutable.ArrayBuffer.empty[Obj]; val seen = mutable.Set.empty[String]; var url = scholars4devBase + "/"
    for (_ <- 0 until 2 if url.nonEmpty && records.size < limit) {
      val parsed = soup(client.get(url))
      nodes(parsed, "main article.row-scholarship").flatMap(card => first(card, "h2.row-title a[href]")).foreach { anchor =>
        val detail = absolute(scholars4devBase, anchor.attr("href"))
        if (!seen(detail) && records.size < limit) { seen += detail; attempt(detail, onError)(parseScholars4devDetail(client.get(detail), detail, fetchedAt)).foreach(records += _) }
      }
      url = first(parsed, "nav.pages a.next[href]").map(a => absolute(scholars4devBase, a.attr("href"))).getOrElse("")
    }; records.toSeq
  }
}
