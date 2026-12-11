package scholarshipmap.collectors

import java.time.{Instant, LocalDate, LocalTime, ZoneId}
import java.time.format.DateTimeFormatter
import java.util.Locale
import scala.util.Try
import org.jsoup.Jsoup
import scala.jdk.CollectionConverters._
import scala.util.matching.Regex
import scholarshipmap.{Catalog, Domain}
import ujson.{Null, Obj, Str}
import Json._

/** One bounded, attributed award per official page. Dates are read on each visit. */
object AwardPages {
  private def pattern(value: String): Regex = ("(?i)" + value).r
  private val day = """\d{1,2} [a-z]{3,9} 20\d{2}"""
  private val usDay = """[a-z]{3,9} \d{1,2},? 20\d{2}"""
  private val clock = """(?:1[0-2]|0?[1-9])(?::[0-5]\d)?\s*[ap]m"""
  private val centralClock = pattern("""([01]?\d|2[0-3])[.:]([0-5]\d) (CEST|CET)\b""")
  private val twenteStamp = s"$day,? ${centralClock.regex}"
  private val weekday = "(?:(?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday) )?"
  private val closeNotice = pattern("""^(?:applications?|(?:the )?application period) (?:are |is |have |has )?(?:now |currently )?(?:closed|ended)\b|^closed for applications\b""")

  case class Page(id: String, provider: String, title: String, url: String,
                  countries: Seq[String], degrees: Seq[String], identity: String,
                  funding: String, awardEvidence: Regex, eligibility: Regex,
                  deadline: Option[Regex] = None, opening: Option[Regex] = None,
                  cycle: Option[Regex] = None, accepting: Option[Regex] = None,
                  deadlineNote: Option[Regex] = None, recurring: Boolean = false)

  val pages = Seq(
    Page("hohenheim", "University of Hohenheim", "DAAD EPOS Scholarship in Agricultural Economics",
      "https://www.uni-hohenheim.de/en/agecon-scholarships", Seq("DE"), Seq("master"), "Agricultural Economics",
      "full", pattern("tuition fees waived.{0,160}living stipend"), pattern("developing countr|work experience"),
      deadlineNote = Some(pattern("scholarship application period:\\s*[a-z]+ \\d+ *- *[a-z]+ \\d+")), recurring = true),
    Page("euroculture", "Euroculture Consortium", "Euroculture Erasmus Mundus Scholarship",
      "https://www.euroculturemaster.eu/application-procedure", Seq("CZ", "DE", "FR", "IT", "NL", "PL", "SE"), Seq("master"), "Euroculture",
      "full", pattern("per month for living expenses.{0,120}full tuition fee waiver"), pattern("first higher education degree|cannot receive|must be able to enter"),
      deadline = Some(pattern(s"Erasmus Mundus scholarship application deadline *- *(?:$day)")),
      opening = Some(pattern(s"Applications open *- *($day)")),
      cycle = Some(pattern("""scholarships are available for the (20\d{2}-20\d{2}) intake"""))),
    Page("bilkent", "Bilkent University", "International Undergraduate Tuition Waiver Scholarships",
      "https://w3.bilkent.edu.tr/international/scholarships-for-international-students/", Seq("TR"), Seq("bachelor"), "Scholarships for International Students",
      "tuition", pattern("partial or full tuition waiver"), pattern("financial assistance|Turkish citizenship")),
    Page("bristol", "University of Bristol", "Think Big Scholarships for International Students",
      "https://www.bristol.ac.uk/students/support/finances/scholarships/think-big-scholarships/", Seq("GB"), Seq("bachelor", "master"), "Think Big",
      "tuition", pattern("funding towards tuition fees"), pattern("eligible course|overseas student for fee purposes|part-time courses"),
      deadline = Some(pattern(s"application deadline is (?:$day) at $clock UK time")),
      cycle = Some(pattern("""applications for (September 20\d{2}) entry""")),
      accepting = Some(pattern("""Think Big Scholarship applications for September 20\d{2} entry are (?:now )?open"""))),
    Page("cambridge-trust", "Cambridge Trust", "Bseisu-University of Cambridge Scholarship",
      "https://www.cambridgetrust.org/scholarship/bseisu-university-of-cambridge-scholarship/", Seq("GB"), Seq("master"), "Bseisu-University of Cambridge Scholarship",
      "full", pattern("University tuition fee.{0,80}Annual maintenance"), pattern("citizens of|premium rate courses|priority will be given"),
      deadlineNote = Some(pattern("funding deadline specific to your course"))),
    Page("goldsmiths", "Goldsmiths, University of London", "Palestinian Scholarship",
      "https://www.gold.ac.uk/fees-funding/scholarships/palestinian-scholarship/", Seq("GB"), Seq("bachelor", "master"), "Palestinian Scholarship",
      "full", pattern("full tuition fee waiver and a living allowance"), pattern("be Palestinian|currently residing|student visa|hold an offer|taught in person|only cover one year"),
      deadline = Some(pattern(s"deadline for submitting a scholarship application (?:will be|is) (?:$day)")),
      opening = Some(pattern(s"Applications for 20\\d{2} entry (?:will open|open|opened) on ($day)")),
      cycle = Some(pattern("""Applications for (20\d{2}) entry"""))),
    Page("ucl", "University College London", "UCL Global Master's Scholarship",
      "https://www.ucl.ac.uk/scholarships/ucl-global-masters-scholarship/", Seq("GB"), Seq("master"), "UCL Global Master's Scholarship",
      "partial", pattern("""value(?: of the bursary is|:)\s*£[\d,]+"""), pattern("overseas fee rate|lower income background|complete admission application|offer of admission"),
      deadline = Some(pattern(s"Deadline: *$clock (?:BST|GMT),? $weekday(?:$day)")),
      cycle = Some(pattern("""Master's degree at UCL in (20\d{2}/\d{2})"""))),
    Page("twente", "University of Twente", "University of Twente Scholarship (UTS)",
      "https://www.utwente.nl/en/education/scholarship-finder/university-of-twente-scholarship/",
      Seq("NL"), Seq("master"), "University of Twente Scholarship (UTS)",
      "partial", pattern("""€\s*[\d,.]+\s*-\s*€\s*[\d,.]+ for one year"""),
      pattern("""provisionally\) admitted|studentnumber|entry visa|English language test|Dutch study loan|best 5 to 10 percent|not available for"""),
      deadline = Some(pattern(s"Application forms? closes? per $twenteStamp")),
      opening = Some(pattern(s"Application forms? opens? per ($twenteStamp)")),
      cycle = Some(pattern("""\(for programmes starting (?:in )?([a-z]+ 20\d{2})\)""")))
  )
  val byId: Map[String, Page] = pages.map(page => page.id -> page).toMap

  private def clean(value: String): String = value.replace('’', '\'').replaceAll("[–—‑]", "-")
    .replaceAll("(?U)\\s+", " ").trim

  private def captured(rule: Option[Regex], text: String): Option[String] =
    rule.toSeq.flatMap(_.findAllMatchIn(text).map(_.group(1))).distinct match {
      case Seq(value) => Some(value)
      case _ => None
    }

  private val calendarDate = pattern(s"$day|$usDay")
  private val ukClock = pattern(clock)

  private case class AwardDate(value: String, zone: Option[String] = None)

  private def awardDate(label: String): Option[AwardDate] =
    calendarDate.findFirstIn(label).flatMap(Normalize.parseDeadline(_)._1).flatMap { date =>
      def timed(time: LocalTime, zone: String): AwardDate =
        AwardDate(LocalDate.parse(date).atTime(time).atZone(ZoneId.of(zone)).toOffsetDateTime.toString, Some(zone))

      centralClock.findFirstMatchIn(label).map { m =>
        // Honour the published abbreviation even when the campus observes daylight saving time.
        val zone = if (m.group(3).equalsIgnoreCase("CET")) "Etc/GMT-1" else "Etc/GMT-2"
        timed(LocalTime.of(m.group(1).toInt, m.group(2).toInt), zone)
      }.orElse {
        ukClock.findFirstIn(label) match {
          case None => Some(AwardDate(date))
          case Some(raw) =>
            val fmt = DateTimeFormatter.ofPattern(if (raw.contains(":")) "h:mma" else "ha", Locale.ENGLISH)
            Try(LocalTime.parse(raw.replace(" ", "").toUpperCase(Locale.ROOT), fmt)).toOption.map(timed(_, "Europe/London"))
        }
      }
    }

  def parse(page: Page, html: String, fetchedAt: Instant): Obj = {
    val doc = Jsoup.parse(html)
    doc.select("script,style,nav,footer,aside,template").remove()
    val body = doc.body()
    val text = clean(body.text())
    val headings = clean(doc.title() + " " + body.select("h1,h2,h3").text())
    require(headings.toLowerCase(Locale.ROOT).contains(page.identity.toLowerCase(Locale.ROOT)), "Award heading missing: " + page.title)
    val evidence = page.awardEvidence.findFirstMatchIn(text).getOrElse(throw new IllegalArgumentException("Funding evidence missing: " + page.title))
    val blocks = body.select("p,li,dd").asScala.map(e => clean(e.text())).filter(_.nonEmpty).distinct
    val citizenship = page.id match {
      case "cambridge-trust" =>
        pattern("""citizens of ([^.;]+)""").findFirstMatchIn(text).toSeq.flatMap(m => Normalize.countriesIn(m.group(1)))
      case "goldsmiths" if blocks.exists(_.equalsIgnoreCase("Be Palestinian")) => Seq("PS")
      case "twente" =>
        val countryList = body.select("ul").asScala.find { list =>
          Seq(list, list.parent()).flatMap(e => Option(e.previousElementSibling()))
            .exists(e => clean(e.text()).equalsIgnoreCase("Countries eligible for this scholarship"))
        }
        countryList.toSeq.flatMap(list => Normalize.countriesIn(list.text()))
      case _ => Seq.empty
    }
    val description = blocks.find(t => page.awardEvidence.findFirstIn(t).nonEmpty).getOrElse(evidence.matched)
    val dates = page.deadline.toSeq.flatMap(_.findAllIn(text)).distinct
    val deadlines = dates.map(awardDate).distinct
    val deadline = if (deadlines.size == 1) deadlines.head else None
    val note = page.deadlineNote.flatMap(_.findFirstIn(text))
    val opening = captured(page.opening, text).flatMap(awardDate).map(_.value)
    val cycle = captured(page.cycle, text)
    val record = Obj("id" -> (page.id + "-award"), "source_id" -> page.id, "source_record_id" -> "award",
      "title" -> page.title, "provider" -> page.provider, "source_url" -> page.url, "official_url" -> page.url,
      "fetched_at" -> fetchedAt.toString, "countries" -> strings(page.countries), "degrees" -> strings(page.degrees),
      "nationalities" -> strings(citizenship), "funding" -> page.funding, "description" -> description.take(900),
      "eligibility_text" -> blocks.filter(t => page.eligibility.findFirstIn(t).nonEmpty).mkString(" ").take(2800),
      "opens_at" -> opt(opening), "cycle" -> opt(cycle), "identity_resolved" -> cycle.nonEmpty,
      "deadline" -> opt(deadline.map(_.value)), "deadline_timezone" -> opt(deadline.flatMap(_.zone)),
      "deadline_text" -> (dates ++ note).distinct.mkString(" / "),
      "deadline_confidence" -> (if (deadline.nonEmpty) "confirmed" else if (page.recurring && note.nonEmpty) "recurring" else "unknown"))
    val explicitlyOpen = page.accepting.exists(_.findFirstIn(text).nonEmpty)
    val notices = blocks.iterator ++ body.select("h1,h2,h3,h4,strong,span,[role=alert],div:matchesOwn((?i)closed)").asScala.iterator.map(e => clean(e.text()))
    if (notices.exists(s => closeNotice.findFirstIn(s).nonEmpty)) record("reported_status") = "closed"
    else if (cycle.nonEmpty && deadline.nonEmpty && (opening.nonEmpty || explicitlyOpen)) {
      record("open_evidence") = if (opening.nonEmpty) "date_window" else "accepting_applications"
      record("official_verified_at") = fetchedAt.toString
      record("reported_status") = "open"
    }
    val state = Catalog.applicationState(record, fetchedAt)
    record("reported_status") = if (state == "unverified") "unknown" else state
    if (state != "open") {
      record("official_verified_at") = Null
      record("open_evidence") = Null
    }
    Domain.scholarship(record)
  }
}
