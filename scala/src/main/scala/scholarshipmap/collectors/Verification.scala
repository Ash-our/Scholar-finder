package scholarshipmap.collectors

import java.nio.file.{Files, Path}
import java.time.{Instant, OffsetDateTime}
import org.jsoup.Jsoup
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.control.NonFatal
import scholarshipmap.Domain
import ujson.{Null, Obj, Str, Value}
import Json._

object Verification {
  def rules(root: Path): Obj = { val path = root.resolve("data/verification-rules.json"); if (Files.exists(path)) Obj.from(ujson.read(Files.readString(path)).obj) else Obj() }
  def matchesRecord(record: Obj, rule: Value): Boolean = rule.obj.get("match").exists { expected => expected.obj.nonEmpty && expected.obj.forall { case (key, value) => record.obj.get(key).exists(actual => value.arrOpt.map(_.contains(actual)).getOrElse(actual == value)) } }
  def fromHtml(record: Obj, rule: Value, html: String, checkedAt: Instant): Obj = {
    if (!matchesRecord(record, rule)) return record
    val parsed = Jsoup.parse(html); parsed.select("script,style,nav,header,footer").remove(); val text = parsed.text()
    val expired = rule.obj.get("review_until").filter(_ != Null).exists(v => checkedAt.isAfter(OffsetDateTime.parse(v.str.replace("Z", "+00:00")).toInstant))
    val closed = "(?i)\\bapplications? (?:are |is |have )?(?:now |currently )?(?:closed|ended)\\b".r.findFirstIn(text).nonEmpty
    val patterns = arr(rule, "patterns")
    val patternsMatch = patterns.nonEmpty && patterns.forall(pattern => ("(?i)" + pattern.str).r.findFirstIn(text).nonEmpty)
    if (expired || closed || !patternsMatch) {
      return Domain.scholarship(merge(record, Obj("official_verified_at" -> Null, "open_evidence" -> Null, "reported_status" -> "unknown", "verification_note" -> "القراءة الرسمية الأحدث لم تؤكد أدلة هذه الدورة؛ يرجى مراجعة البرنامج مباشرة.")))
    }
    val values = merge(record, rule.obj.getOrElse("updates", Obj()))
    values("official_url") = rule("url"); values("official_verified_at") = checkedAt.toString; values("identity_resolved") = true
    values("reported_status") = "open"; values("open_evidence") = str(rule, "open_evidence", "accepting_applications")
    values("verification_note") = "تمت قراءة صفحة الجهة الرسمية مباشرة ومطابقة أدلة البرنامج والدورة والموعد. " + str(rule, "note", "راجع شروط الأهلية الكاملة قبل التقديم.") + " بصمة دليل الصفحة: " + sha256(html)
    Domain.scholarship(values)
  }
  def verifyOne(record: Obj, known: Obj, client: PageClient, onError: Adapters.OnError, checkedAt: Instant = Instant.now()): Obj = {
    known.obj.get(str(record, "id")).filter(matchesRecord(record, _)) match {
      case None => record
      case Some(rule) =>
        try {
          val verified = fromHtml(record, rule, client.get(str(rule, "url")), checkedAt)
          if (verified("official_verified_at") == Null) onError(str(rule, "url"), new IllegalArgumentException("Current official call did not match the reviewed evidence"))
          verified
        } catch { case NonFatal(error) => onError(str(rule, "url"), error); record }
    }
  }
}
