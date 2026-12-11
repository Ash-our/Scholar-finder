package scholarshipmap.collectors

import java.time.{Instant, LocalDateTime, OffsetDateTime, ZoneId}
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.jsoup.Jsoup
import scala.jdk.CollectionConverters._
import scala.util.Try
import scholarshipmap.Domain
import ujson.{Obj, Value}
import Json._

/** Public Campus France application forms publish the award, intake and both local timestamps together. */
private[scholarshipmap] object ApplicationPortal {
  val host = "campusfrance.smapply.io"
  private val direct = """^https://campusfrance\.smapply\.io/prog/[A-Za-z0-9_-]+/?$""".r
  private val mopga = """^https://(?:www\.)?campusfrance\.org/en/mopga-(20\d{2})(?:-visiting-fellowship-program-for-early-career-researchers)?/?$""".r
  val candidateUrls: Value = Obj("$regex" -> (direct.regex + "|" + mopga.regex))
  private val year = """\b20\d{2}\b""".r
  private val award = """\b(?:scholarships?|fellowships?|grants?)\b""".r
  private val paris = ZoneId.of("Europe/Paris")
  private val stamp = """(\d{1,2} [A-Za-z]{3} 20\d{2} \d{2}:\d{2})\s*\((CEST|CET)\)""".r
  private val format = DateTimeFormatter.ofPattern("d MMM uuuu HH:mm", Locale.ENGLISH)
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)

  def url(record: Obj): Option[String] = str(record, "official_url") match {
    case direct() => Some(str(record, "official_url"))
    case mopga(intake) if str(record, "title").toLowerCase(Locale.ROOT).contains("mopga " + intake) =>
      Some(s"https://$host/prog/mopga_$intake/")
    case _ => None
  }

  private def words(title: String): List[String] =
    title.toLowerCase(Locale.ROOT).split("[^a-z0-9]+").toList.filter(_.nonEmpty)
      .filterNot(Set("the", "of", "for", "and", "in", "program", "programme"))

  private def matchesHeading(heading: String, title: String): Boolean = {
    val name = words(heading)
    val years = year.findAllIn(heading).toSet
    years.size == 1 && years == year.findAllIn(title).toSet &&
      award.findFirstIn(name.mkString(" ")).nonEmpty && name.size >= 4 && words(title).containsSlice(name)
  }

  private def moment(label: String): Option[OffsetDateTime] = label match {
    case stamp(value, abbreviation) => Try {
      val local = LocalDateTime.parse(value, format)
      val offset = java.time.ZoneOffset.ofHours(if (abbreviation == "CEST") 2 else 1)
      require(paris.getRules.getValidOffsets(local).contains(offset))
      local.atOffset(offset)
    }.toOption
    case _ => None
  }

  private def cycleAgrees(record: Obj, heading: String, opening: OffsetDateTime, closing: OffsetDateTime): Boolean = {
    val cycle = str(record, "cycle").toLowerCase(Locale.ROOT)
    val cycleYears = year.findAllIn(cycle).toSet
    val expected = if (cycle.endsWith("application cycle")) Set(opening.getYear.toString, closing.getYear.toString)
                   else year.findAllIn(heading).toSet
    cycleYears.subsetOf(expected)
  }

  private def deadlineAgrees(record: Obj, closing: OffsetDateTime): Boolean =
    record.obj.get("deadline").flatMap(_.strOpt).forall { value =>
      value == closing.toLocalDate.toString || Try(OffsetDateTime.parse(value).toInstant == closing.toInstant).getOrElse(false)
    }

  def fromHtml(record: Obj, url: String, html: String, checkedAt: Instant): Obj = {
    val doc = Jsoup.parse(html)
    doc.select("script,style,nav,footer,aside,template,[hidden]").remove()
    val body = doc.body()
    val text = body.text().replace('\u00a0', ' ')
    val names = body.select("h1,h2").asScala.map(_.text()).filter(h => award.findFirstIn(h.toLowerCase(Locale.ROOT)).nonEmpty).distinct
    val cards = body.select(".sma-profile-profile-card-dates").asScala
    val periods = cards.map { card =>
      (card.select(".sma-automation-open-date").text(), card.select(".sma-automation-deadline").text())
    }.toList.distinct
    val proof = for {
      name <- names.headOption if names.size == 1 && matchesHeading(name, str(record, "title"))
      (start, end) <- periods.headOption if periods.size == 1
      opening <- moment(start)
      closing <- moment(end) if closing.isAfter(opening) && deadlineAgrees(record, closing) && cycleAgrees(record, name, opening, closing)
    } yield (opening, closing)
    proof match {
      case Some((opening, closing)) if !Verification.withdrawn(text) =>
        Domain.scholarship(merge(record, Obj("official_url" -> url, "identity_resolved" -> true,
          "official_verified_at" -> checkedAt.toString, "open_evidence" -> "date_window", "reported_status" -> "unknown",
          "opens_at" -> opening.toString, "deadline" -> closing.toString, "deadline_timezone" -> paris.getId,
          "deadline_confidence" -> "confirmed", "deadline_text" -> closing.toString,
          "verification_note" -> ("طابقنا اسم المنحة ودورتها وموعدَي الفتح والإغلاق في بوابة التقديم الرسمية. بصمة الصفحة: " + sha256(html)))))
      case _ => Verification.unconfirmed(record)
    }
  }
}
