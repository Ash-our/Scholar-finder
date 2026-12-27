package scholarshipmap.collectors

import java.net.URI
import java.nio.file.{Files, Path}
import java.time.{Instant, OffsetDateTime}
import org.jsoup.Jsoup
import scala.util.control.NonFatal
import scholarshipmap.Domain
import ujson.{Arr, Null, Obj, Value}
import Json._

object Verification {
  def rules(root: Path): Obj = { val path = root.resolve("data/verification-rules.json"); if (Files.exists(path)) Obj.from(ujson.read(Files.readString(path)).obj) else Obj() }

  private[collectors] def pageHosts(rule: Value): Seq[String] =
    (rule +: arr(rule, "supporting_pages")).map(page => URI.create(str(page, "url")).getHost).distinct

  def hosts(known: Obj): Seq[String] =
    (known.obj.values.flatMap(pageHosts).toSeq :+ ApplicationPortal.host).distinct

  private def selectors(rule: Value): Seq[Value] = rule.obj.get("match").toSeq ++ arr(rule, "listings")
  private def matches(record: Obj, selector: Value): Boolean = selector.obj.nonEmpty && selector.obj.forall {
    case (key, value) => record.obj.get(key).exists(actual => value.arrOpt.fold(actual == value)(_.contains(actual)))
  }
  def matchesRecord(record: Obj, rule: Value): Boolean = selectors(rule).exists(matches(record, _))

  // A rule for another listing must identify the award and distinguish the intake.
  private def reusable(selector: Value): Boolean =
    selector.obj.get("title").exists(_.strOpt.exists(_.nonEmpty)) &&
      (selector.obj.contains("cycle") || selector.obj.contains("deadline"))

  private val intakeYear = """(?<![0-9])20[0-9]{2}(?![0-9])""".r
  private def hasIntake(record: Obj, selector: Value): Boolean =
    Seq("cycle", "deadline", "title").filter(selector.obj.contains).exists(k => intakeYear.findFirstIn(str(record, k)).nonEmpty)

  def candidateQuery(known: Obj): Obj = {
    val titles = known.obj.values.flatMap(selectors).filter(reusable).map(_("title").str).toSet
    Obj("$or" -> Arr(Obj("id" -> Obj("$in" -> strings(known.obj.keys))),
      Obj("title" -> Obj("$in" -> strings(titles))), Obj("official_url" -> ApplicationPortal.candidateUrls)))
  }

  private val closureNotices = Seq(
    """applications? (?:are |is |have )?(?:now |currently )?(?:closed|ended)""",
    """(?:no longer|not currently) accepting applications""",
    """only self[- ]funded (?:applications|places)|self[- ]funded (?:applications|places) only""",
    """no (?:[\w-]+ ){0,4}(?:scholarships?|fellowships?|grants?) (?:are|will be|available|offered)""",
    """(?:scholarships?|fellowships?|funding|grants?)(?: \([A-Z]+\))? (?:are |is |will |will be )?(?:not (?:be )?(?:available|offered|awarded)|unavailable|withdrawn|suspended)"""
  ).map(pattern => ("(?i)\\b(?:" + pattern + ")\\b").r)
  private[collectors] def withdrawn(text: String): Boolean = closureNotices.exists(_.findFirstIn(text).nonEmpty)

  private[collectors] def unconfirmed(record: Obj): Obj = Domain.scholarship(merge(record, Obj(
    "official_verified_at" -> Null, "open_evidence" -> Null, "reported_status" -> "unknown",
    "verification_note" -> "القراءة الرسمية الأحدث لم تؤكد أدلة هذه الدورة؛ يرجى مراجعة البرنامج مباشرة.")))

  def hasOutcome(record: Obj): Boolean =
    record("official_verified_at") != Null || str(record, "reported_status") == "closed"

  private def visibleText(html: String): String = {
    val parsed = Jsoup.parse(html)
    parsed.select("script,style,nav,header,footer,aside,template,[hidden]").remove()
    parsed.text()
  }

  private def matchesAll(page: Value, text: String, key: String = "patterns"): Boolean = {
    val patterns = arr(page, key)
    patterns.nonEmpty && patterns.forall(pattern => ("(?i)" + pattern.str).r.findFirstIn(text).nonEmpty)
  }

  def fromHtml(record: Obj, rule: Value, html: String, checkedAt: Instant,
      supportingPage: String => Option[String] = _ => None): Obj = {
    if (!matchesRecord(record, rule)) return record
    val text = visibleText(html)
    val expired = rule.obj.get("review_until").filter(_ != Null).exists(v => checkedAt.isAfter(OffsetDateTime.parse(v.str.replace("Z", "+00:00")).toInstant))
    if (expired) return unconfirmed(record)
    // Only a reviewed, intake-specific closure can replace the open-call evidence.
    if (matchesAll(rule, text, "closed_patterns")) return Domain.scholarship(merge(record, Obj(
      "official_url" -> rule("url"), "official_verified_at" -> Null, "open_evidence" -> Null,
      "reported_status" -> "closed", "verification_note" -> "أعلنت الجهة الرسمية إغلاق التقديم لهذه الدورة.")))
    // Exclude only the reviewed, literal terms for losing an existing award.
    // A changed term or a separate closure notice still invalidates the proof.
    val notices = arr(rule, "award_conditions").foldLeft(text) { (body, term) =>
      body.replace(term.str, " ")
    }
    if (withdrawn(notices) || !matchesAll(rule, text)) return unconfirmed(record)
    // Funding terms and admission dates can be on different pages. Never pool their text.
    val digests = Seq.newBuilder[String]
    digests += sha256(html)
    val supported = arr(rule, "supporting_pages").forall { page =>
      supportingPage(page("url").str).exists { body =>
        val content = visibleText(body)
        digests += sha256(body)
        !withdrawn(content) && matchesAll(page, content)
      }
    }
    if (!supported) return unconfirmed(record)
    val values = merge(record, rule.obj.getOrElse("updates", Obj()))
    values("official_url") = rule("url"); values("official_verified_at") = checkedAt.toString; values("identity_resolved") = true
    values("reported_status") = "open"; values("open_evidence") = str(rule, "open_evidence", "accepting_applications")
    values("verification_note") = "تمت قراءة صفحة الجهة الرسمية مباشرة ومطابقة أدلة البرنامج والدورة والموعد. " + str(rule, "note", "راجع شروط الأهلية الكاملة قبل التقديم.") + " بصمة دليل الصفحة: " + digests.result().mkString(", ")
    Domain.scholarship(values)
  }

  def verifyOne(record: Obj, known: Obj, client: PageClient, onError: Adapters.OnError, checkedAt: Instant = Instant.now()): Obj = {
    var currentUrl = ""
    def read(url: String): String = {
      currentUrl = url
      val html = client.get(url)
      // NUS can return a script-only challenge with HTTP 200. It supplies no evidence either way.
      if (html.contains("/_Incapsula_Resource?") && Jsoup.parse(html).body().text().isEmpty)
        throw new java.io.IOException("Official page returned an access challenge")
      html
    }
    def check(parse: => Obj): Obj = try {
      val verified = parse
      if (!hasOutcome(verified)) onError(currentUrl, new IllegalArgumentException("Current official call did not match the reviewed evidence"))
      verified
    } catch { case NonFatal(error) => onError(currentUrl, error); record }

    val rules = known.obj.get(str(record, "id")) match {
      case Some(pinned) if !matchesRecord(record, pinned) => return record
      case Some(pinned) => Seq(pinned)
      case None => known.obj.values.filter(rule => selectors(rule).exists(s => reusable(s) && matches(record, s) && hasIntake(record, s))).toSeq
    }
    rules match {
      case Seq(rule) => check(fromHtml(record, rule, read(str(rule, "url")), checkedAt, url => Some(read(url))))
      case Seq() => ApplicationPortal.url(record).fold(record)(url => check(ApplicationPortal.fromHtml(record, url, read(url), checkedAt)))
      case _ => record
    }
  }
}
