package scholarshipmap.collectors

import java.net.URI
import java.nio.file.{Files, Path}
import java.time.Instant
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.{Document, Element}
import scala.collection.mutable
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.control.NonFatal
import scholarshipmap.Domain
import ujson.{Arr, Null, Obj, Str, Value}
import Json._
import Normalize._

object Adapters {
  type OnError = (String, Throwable) => Unit
  val finderBase = "https://scholarship-finder.fly.dev"
  val iefaBase = "https://www.iefa.org"
  val scholarpalBase = "https://scholarpal.io"
  val scholars4devBase = "https://www.scholars4dev.com"
  val amideastBase = "https://www.amideast.org"
  val sgfp = amideastBase + "/west-bank/find-a-scholarship/graduate-study/sousou-graduate-fellows-program-sgfp"
  val defaultSources = Seq("amideast", "scholars4dev", "finder", "official", "scholarpal", "iefa")
  val limits: Map[String, Int] = Map("finder" -> 400, "iefa" -> 80, "scholarpal" -> 150, "official" -> 30, "scholars4dev" -> 20, "amideast" -> 10)
  def programmes(root: Path): Seq[Obj] = ujson.read(Files.readString(root.resolve("data/official-programmes.json"))).arr.toSeq.map(_.obj).map(Obj.from(_))
  def hosts(source: String, root: Path): Seq[String] = source match {
    case "finder" => Seq("scholarship-finder.fly.dev")
    case "iefa" => Seq("www.iefa.org")
    case "scholarpal" => Seq("scholarpal.io")
    case "scholars4dev" => Seq("www.scholars4dev.com", "scholars4dev.com")
    case "amideast" => Seq("www.amideast.org")
    case "official" => programmes(root).map(p => URI.create(str(p, "source_url")).getHost).distinct
    case _ => throw new IllegalArgumentException(s"Unknown source: $source")
  }
  private def soup(html: String): Document = Jsoup.parse(html)
  private def nodes(element: Element, selector: String): Seq[Element] = element.select(selector).asScala.toSeq
  private def absolute(base: String, href: String): String = new java.net.URL(new java.net.URL(base), href).toExternalForm
  private def first(element: Element, selector: String): Option[Element] = Option(element.selectFirst(selector))
  private def deadlineFields(raw: String): Obj = { val (date, confidence) = parseDeadline(raw); Obj("deadline" -> opt(date), "deadline_text" -> raw, "deadline_confidence" -> confidence) }
  private def base(id: String, source: String, key: String, title: String, url: String, fetchedAt: Instant): Obj = Obj("id" -> id, "source_id" -> source, "source_record_id" -> key, "title" -> title, "source_url" -> url, "fetched_at" -> fetchedAt.toString)
  private def attempt[A](url: String, onError: OnError)(body: => A): Option[A] = try Some(body) catch { case NonFatal(error) => onError(url, error); None }

  def parseFinderIndex(html: String, fetchedAt: Instant): Seq[Obj] = nodes(soup(html), "article.item").flatMap { item =>
    first(item, "h2 a[href]").flatMap { anchor =>
      "^/s/(\\d+)$".r.findFirstMatchIn(anchor.attr("href")).map { id =>
        val facts = factPairs(item); val providerText = text(item.selectFirst(".provider")); val split = providerText.lastIndexOf(" · ")
        val provider = if (split >= 0) providerText.take(split) else providerText; val location = if (split >= 0) providerText.drop(split + 3) else ""
        val record = merge(base("finder-" + id.group(1), "finder", id.group(1), anchor.text(), finderBase + anchor.attr("href"), fetchedAt), deadlineFields(facts.getOrElse("deadline", "")))
        record("provider") = provider; record("official_url") = opt(first(item, "a.official[href]").map(_.attr("href")))
        record("countries") = strings(countriesIn(location)); record("degrees") = strings(degreesIn(facts.getOrElse("level", "")))
        record("funding") = fundingIn(facts.getOrElse("funding", "")); record("cycle") = opt(facts.get("application cycle").filter(_.nonEmpty))
        record("nationalities") = Arr(); record("eligibility_text") = facts.get("who may apply").filter(_.nonEmpty).map("Who may apply: " + _).getOrElse("")
        record("source_checked_at") = opt(parseDeadline(facts.getOrElse("last checked", ""))._1.map(_ + "T00:00:00Z"))
        Domain.scholarship(record)
      }
    }
  }
  def enrichFinderDetail(record: Obj, html: String): Obj = {
    val parsed = soup(html); val main = first(parsed, "article.detail-card").getOrElse(parsed); val facts = factPairs(main)
    val eligibility = text(main.selectFirst("section.action-panel")); val (minimum, scale) = extractGpa(eligibility); val result = copy(record)
    result("fields") = strings(fieldsIn(facts.getOrElse("fields of study", ""))); result("description") = facts.getOrElse("funding details", "").take(1500)
    result("eligibility_text") = (str(record, "eligibility_text") + "\n" + eligibility).trim.take(3000)
    result("minimum_gpa") = minimum.map(ujson.Num(_)).getOrElse(Null); result("gpa_scale") = scale.map(ujson.Num(_)).getOrElse(Null)
    facts.get("host institution").filter(_.nonEmpty).foreach(v => result("provider") = v)
    facts.get("host country").filter(_.nonEmpty).foreach(v => result("countries") = strings(countriesIn(v)))
    facts.get("level of study").filter(_.nonEmpty).foreach(v => result("degrees") = strings(degreesIn(v)))
    if (eligibility.nonEmpty) result("extra_requirements") = strings(Seq("راجع متطلبات اللغة والمؤهل والشروط الأخرى في صفحة المنحة"))
    Domain.scholarship(result)
  }
  private def collectFinder(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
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
  private def collectIefa(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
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

  private def structured(parsed: Document): Seq[Value] = nodes(parsed, "script[type=application/ld+json]").flatMap(node => Try(ujson.read(node.data())).toOption.toSeq.flatMap(v => v.arrOpt.map(_.toSeq).getOrElse(Seq(v)))).filter(_.objOpt.nonEmpty)
  def parseScholarpalIndex(html: String): Seq[String] = structured(soup(html)).filter(v => str(v, "@type") == "CollectionPage").flatMap(v => arr(v, "itemListElement")).map(v => str(v, "url")).filter(url => Try(PublicClient.requestUri(url)).toOption.exists(u => u.getHost == "scholarpal.io" && Option(u.getPath).exists(_.startsWith("/scholarships/")))).distinct
  def parseScholarpalDetail(html: String, url: String, fetchedAt: Instant): Obj = {
    val parsed = soup(html); val programme = structured(parsed).find(v => str(v, "@type") == "EducationalOccupationalProgram").getOrElse(throw new IllegalArgumentException("No public scholarship structured data"))
    def fact(label: String): String = nodes(parsed, "p").find(_.text().trim == label).flatMap(n => Option(n.nextElementSibling()).filter(_.tagName() == "p")).map(_.text()).getOrElse("")
    val deadline = first(parsed, "[data-testid=detail-deadline]"); val raw = deadline.map(_.text()).getOrElse("")
    val official = nodes(parsed, "main a[href]").find { a =>
      val href = Try(URI.create(absolute(scholarpalBase, a.attr("href")))).toOption
      Set("apply on official website", "visit official website", "official scholarship page", "apply on official site", "apply now")(a.text().trim.toLowerCase(Locale.ROOT)) && href.exists(u => u.getScheme == "https" && u.getHost != null && !Set("scholarpal.io", "www.google.com")(u.getHost))
    }
    val slug = URI.create(url).getPath.stripSuffix("/").split("/").last
    val record = merge(base("scholarpal-" + sha256(slug).take(24), "scholarpal", slug.take(150), str(programme, "name", text(parsed.selectFirst("h1"))), url, fetchedAt), deadlineFields(raw))
    deadline.map(_.attr("data-deadline-state")).filter(Set("unconfirmed", "estimated")).foreach { state => record("deadline") = Null; record("deadline_confidence") = (if (state == "estimated") "estimated" else "unknown") }
    record("provider") = text(parsed.selectFirst("[data-testid=detail-institution]")); record("official_url") = opt(official.map(a => absolute(scholarpalBase, a.attr("href"))))
    record("countries") = strings(countriesIn(fact("Country"))); record("degrees") = strings(degreesIn(str(programme, "occupationalCategory")))
    record("funding") = fundingIn(programme.obj.get("offers").map(v => str(v, "description")).getOrElse("")); record("description") = str(programme, "description").take(900); record("eligibility_text") = str(programme, "description").take(1500)
    record("extra_requirements") = strings(Seq("راجع شروط الجنسية والإقامة واللغة والدورة في المصدر الرسمي"))
    Domain.scholarship(record)
  }
  private def collectScholarpal(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val urls = Seq("/scholarships-for-palestinians", "/scholarships/fully-funded", "/scholarships/deadlines/next-30-days").flatMap(path => attempt(scholarpalBase + path, onError)(parseScholarpalIndex(client.get(scholarpalBase + path))).getOrElse(Seq.empty)).distinct
    urls.take(limit).flatMap(url => attempt(url, onError)(parseScholarpalDetail(client.get(url), url, fetchedAt)))
  }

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
  private def collectScholars4dev(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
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

  def parseAmideastDetail(html: String, url: String, fetchedAt: Instant): Obj = {
    val parsed = soup(html); val title = first(parsed, "main#content h1.page-title").orElse(first(parsed, "h1")).getOrElse(throw new IllegalArgumentException("No official programme title"))
    val body = first(parsed, "main#content .field--name-body").getOrElse(throw new IllegalArgumentException("No official programme content"))
    val name = title.text(); val bodyText = body.text()
    require("(?i)scholarship|fellow|fulbright|hope fund|SGFP".r.findFirstIn(name).nonEmpty, "Reference page is not an individual funding programme")
    val opens = "(?i)Opens:\\s*([A-Za-z]+\\s+\\d{1,2},?\\s+20\\d{2})".r.findFirstMatchIn(bodyText).map(_.group(1)); val closes = "(?i)Closes:\\s*([A-Za-z]+\\s+\\d{1,2},?\\s+20\\d{2})".r.findFirstMatchIn(bodyText).map(_.group(1))
    val opening = opens.flatMap(v => parseDeadline(v)._1); val closedOn = "(?i)\\bapplications?\\s+closed\\s+on\\s+([A-Za-z]+\\s+\\d{1,2},?\\s+20\\d{2})".r.findFirstMatchIn(bodyText).map(_.group(1))
    val (deadline, confidence) = closedOn.orElse(closes).map(parseDeadline).getOrElse((None, "unknown"))
    val closed = closedOn.nonEmpty || "(?i)(?:applications?|application period|competition).{0,90}(?:are now closed|is now closed|has closed|are closed|is closed)".r.findFirstIn(bodyText).nonEmpty
    val isSgfp = name.contains("SGFP") && opening.nonEmpty && deadline.nonEmpty && bodyText.contains("Fall 2027")
    val destinations = if (name.contains("SGFP")) Seq("GB", "US") else if (name.toLowerCase(Locale.ROOT).contains("ireland")) Seq("IE") else if ("(?i)fulbright|hope fund".r.findFirstIn(name).nonEmpty) Seq("US") else Seq.empty
    val key = sha256(url).take(20); val record = base("amideast-" + key, "amideast", key, name, url, fetchedAt)
    record("title_ar") = if (name.contains("SGFP")) Str("برنامج سوسو لزملاء الدراسات العليا") else Null
    record("provider") = "Amideast"; record("official_url") = url; record("countries") = strings(destinations); record("degrees") = strings(degreesIn(bodyText.take(900).replace('’', '\'')))
    record("fields") = Arr(); record("funding") = (if ("(?i)tuition gap|supplemental|supplementary".r.findFirstIn(bodyText).nonEmpty) "partial" else "unknown")
    record("description") = bodyText.take(800); record("eligibility_text") = bodyText.take(2800); record("nationalities") = Arr()
    record("extra_requirements") = strings(Seq("الأهلية قد تعتمد على الهوية الفلسطينية أو الأصل الفلسطيني، إضافة إلى القبول والحاجة المالية؛ راجع الشروط كاملة"))
    record("cycle") = if (bodyText.contains("Fall 2027")) Str("Fall 2027") else Null; record("opens_at") = opt(opening); record("deadline") = opt(deadline)
    record("deadline_text") = (if (opens.nonEmpty && closes.nonEmpty) "Opens: " + opens.get + "; closes: " + closes.get else "راجع إعلان الدورة وحالة التقديم في الصفحة الرسمية")
    record("deadline_confidence") = confidence; record("reported_status") = (if (closed) "closed" else if (isSgfp) "open" else "unknown")
    // A closure can coexist with stale date text, so it must clear open proof too.
    record("open_evidence") = if (isSgfp && !closed) Str("date_window") else Null; record("official_verified_at") = if (isSgfp && !closed) Str(fetchedAt.toString) else Null
    record("identity_resolved") = true; record("verification_note") = (if (isSgfp && !closed) "قراءة مباشرة لإعلان الجهة الرسمية؛ دعم SGFP يسد فجوة الرسوم ولا يعد تمويلًا كاملًا." else "")
    Domain.scholarship(record)
  }
  private def collectAmideast(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val categories = Seq("/west-bank/find-a-scholarship/graduate-study", "/west-bank/find-a-scholarship/undergraduate-study")
    val urls = (Seq(sgfp) ++ categories.flatMap(path => attempt(amideastBase + path, onError)(nodes(soup(client.get(amideastBase + path)), "main#content h2.sublanding-header2 a[href]").map(a => absolute(amideastBase, a.attr("href")))).getOrElse(Seq.empty))).distinct
    urls.take(limit).flatMap(url => attempt(url, onError)(parseAmideastDetail(client.get(url), url, fetchedAt)))
  }

  def collect(source: String, root: Path, client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    require(limit > 0, "Source limit must be positive")
    source match {
      case "finder" => collectFinder(client, limit, fetchedAt, onError)
      case "iefa" => collectIefa(client, limit, fetchedAt, onError)
      case "scholarpal" => collectScholarpal(client, limit, fetchedAt, onError)
      case "scholars4dev" => collectScholars4dev(client, limit, fetchedAt, onError)
      case "amideast" => collectAmideast(client, limit, fetchedAt, onError)
      case "official" =>
        val known = Verification.rules(root)
        programmes(root).take(limit).flatMap { seed => attempt(str(seed, "source_url"), onError) {
          val record = copy(seed); record("fetched_at") = fetchedAt.toString
          val validated = Domain.scholarship(record); val rule = known.obj.get(str(record, "id")).getOrElse(throw new IllegalArgumentException("Official programme has no reviewed verification rule"))
          val verified = Verification.fromHtml(validated, rule, client.get(str(record, "source_url")), fetchedAt)
          if (verified("official_verified_at") == Null) onError(str(record, "source_url"), new IllegalArgumentException("Current official call no longer matches the reviewed evidence"))
          verified
        } }
      case _ => throw new IllegalArgumentException(s"Unknown source: $source")
    }
  }
}
