package scholarshipmap.collectors

import java.time.Instant
import java.util.Locale
import scholarshipmap.Domain
import ujson.{Arr, Null, Obj, Str}
import Json._
import Normalize._

private[collectors] trait AmideastAdapter extends SourceAdapter {
  val amideastBase = "https://www.amideast.org"
  private val hub = amideastBase + "/west-bank/"
  val sgfp = hub + "sousou-graduate-fellows-program-sgfp/"
  private val fulbright = amideastBase + "/fulbright/?country=west-bank"
  private val hopeFund = amideastBase + "/hope-fund/?country=west-bank"
  // Preserve the record IDs used by MongoDB and Kafka before the site moved.
  private val legacyPaths = Map(
    sgfp -> "graduate-study/sousou-graduate-fellows-program-sgfp",
    (hub + "ireland-palestine-scholarship-programme/") -> "graduate-study/ireland-palestine-scholarship-programme",
    fulbright -> "graduate-study/fulbright-foreign-student-program",
    hopeFund -> "undergraduate-study/hope-fund-supplemental"
  )

  private val amideastDateValue = "(?i)(?:" +
    """\b\d{1,2} [a-z]{3,9} 20\d{2}\b|""" +
    "(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+\\d{1,2}(?:st|nd|rd|th)?(?:,?\\s+20\\d{2}(?!\\d))?" +
    "(?:\\s+at\\s+(?:\\d{1,2}(?::\\d{2})?\\s*(?:a\\.?m\\.?|p\\.?m\\.?)?|noon|midnight)(?:\\s+(?:[A-Z]{2,6}|UTC[+-]\\d{1,2}(?::?\\d{2})?|GMT[+-]\\d{1,2}(?::?\\d{2})?)|\\s+\\((?:[A-Z]{2,6}|UTC[+-]\\d{1,2}(?::?\\d{2})?|GMT[+-]\\d{1,2}(?::?\\d{2})?)\\))?)?" +
    "|20\\d{2}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}/20\\d{2}(?!\\d))"
  private val amideastOpeningLabel = "(?i)\\b(?:application\\s+)?(?:opens?|opening date)\\s*(?::|is|on|by)?\\s*"
  private val amideastDeadlineLabels = Seq(
    "(?i)\\b(?:application\\s+)?(?:deadline|closing date|last date to apply|closes?)\\s*(?::|is|on|by)?\\s*",
    "(?i)\\bapplications?(?:\\s+for\\s+the\\s+20\\d{2}\\s+cycle)?\\s+(?:(?:will\\s+)?close[sd]?|end[sd]?|due)\\s+(?:on|by)?\\s*",
    "(?i)\\bapplications?\\s+(?:are\\s+)?(?:accepted|received|considered)\\b[^.;\\n]*?\\buntil\\s*"
  )
  private def amideastFields(text: String): Seq[String] = {
    val declared = Seq(
      "(?is)\\b(?:most|all|a wide variety of)\\s+fields?\\s+of\\s+study\\s*,?\\s+including\\s+([^.;]+)",
      "(?is)\\bfields?\\s+of\\s+study\\s*(?::|,?\\s+including|\\s+include|\\s+are)\\s*([^.;]+)"
    ).iterator.flatMap(_.r.findFirstMatchIn(text).map(_.group(1))).take(1).toSeq.headOption.getOrElse("")
    if (declared.isEmpty) Seq.empty
    else {
      val normalized = declared.toLowerCase(Locale.ROOT).replaceAll("social sciences?", "")
      val fields = fieldsIn(declared)
      val socialSciences = if ("(?i)\\bsocial sciences?\\b".r.findFirstIn(declared).nonEmpty) Seq("social_sciences") else Seq.empty
      val naturalSciences = if ("\\bscience\\b".r.findFirstIn(normalized).nonEmpty && !fields.contains("natural_sciences")) Seq("natural_sciences") else Seq.empty
      (fields ++ socialSciences ++ naturalSciences).distinct
    }
  }
  private val amideastNextDateLabel = "(?i)\\b(?:opens?|opening date|closes?|closing date|application deadline|deadline|last date to apply|applications?\\s+(?:(?:will\\s+)?close[sd]?|end[sd]?|due))\\s*(?::|is|on|by)?\\s*"
  private def amideastLabeledDates(text: String, labels: String): Seq[(String, Boolean)] = {
    val labelMatches = labels.r.findAllMatchIn(text).toSeq
    labelMatches.indices.flatMap { index =>
      val label = labelMatches(index)
      val clauseEnd = labelMatches.lift(index + 1).map(_.start).getOrElse(text.length)
      val unboundedClause = text.substring(label.end, clauseEnd)
      val clause = amideastNextDateLabel.r.findFirstMatchIn(unboundedClause).map(m => unboundedClause.take(m.start)).getOrElse(unboundedClause)
      val boundedClause = clause.takeWhile(char => char != '.' && char != ';' && char != '\n')
      val dates = amideastDateValue.r.findAllMatchIn(boundedClause).toSeq
      dates.map { date =>
        val after = boundedClause.substring(date.end)
        val hasAlternative = "(?is)^\\s*(?:or|and|/|–|-)\\s*".r.findFirstIn(after).exists { connector =>
          amideastDateValue.r.findFirstIn(after.substring(connector.length)).nonEmpty ||
            "(?i)(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+\\d{1,2}\\b".r.findFirstIn(after.substring(connector.length)).nonEmpty
        }
        (date.matched, hasAlternative)
      }
    }
  }
  private def parseAmideastDate(raw: String): (Option[String], String) = {
    val ambiguousNumeric = "^(\\d{1,2})/(\\d{1,2})/20\\d{2}$".r
    raw.trim match {
      case ambiguousNumeric(first, second) if first.toInt <= 12 && second.toInt <= 12 => (None, "unknown")
      case value => parseDeadline(value)
    }
  }
  private def amideastDate(text: String, labels: String): (Option[String], Option[String], String) = {
    val mentions = amideastLabeledDates(text, labels)
    val parsed = mentions.map { case (raw, _) => raw -> parseAmideastDate(raw) }
    val dates = parsed.flatMap(_._2._1).distinct
    val hasUnknown = parsed.exists(_._2._2 == "unknown")
    val hasRecurring = parsed.exists(_._2._2 == "recurring")
    val ambiguous = mentions.exists(_._2) || hasUnknown || dates.size > 1 || (dates.nonEmpty && hasRecurring) || (hasRecurring && parsed.size != 1)
    if (!ambiguous && dates.size == 1) (dates.headOption, parsed.headOption.map(_._1), "confirmed")
    else if (!ambiguous && hasRecurring) (None, parsed.headOption.map(_._1), "recurring")
    else (None, parsed.headOption.map(_._1), "unknown")
  }
  private def amideastDestinations(text: String): Seq[String] = {
    val destinationPhrases = Seq(
      "(?i)\\b(?:study|studies|studying)\\s+in\\s+([^.;]+)",
      "(?i)\\buniversit(?:y|ies)\\s+in\\s+([^.;]+)",
      "(?i)\\bprogrammes?\\s+in\\s+([^.;]+)",
      "(?i)\\bprograms?\\s+in\\s+([^.;]+)"
    ).flatMap(_.r.findAllMatchIn(text).map(_.group(1)))
    destinationPhrases.flatMap(phrase => countriesIn(phrase.split("(?i)\\s+for (?:applicants|students)\\b", 2).head)).distinct.sorted
  }
  private def amideastCycle(text: String): Option[String] =
    "(?i)\\b(?:Fall|Spring)\\s+20\\d{2}\\b".r.findFirstIn(text)
      .orElse("\\b20\\d{2}[–-]20\\d{2}\\b".r.findFirstIn(text))
      .orElse("""\b(20\d{2})[–-](\d{2})\b""".r.findFirstMatchIn(text).collect {
        case m if (m.group(1).toInt + 1) % 100 == m.group(2).toInt => m.group(1) + "-" + (m.group(1).toInt + 1)
      })

  def parseAmideastDetail(html: String, url: String, fetchedAt: Instant): Obj = {
    val main = first(soup(html), "main#content, main#main-content").getOrElse(throw new IllegalArgumentException("No official programme content"))
    val name = first(main, "h1").map(_.text()).getOrElse(throw new IllegalArgumentException("No official programme title"))
    // Regional pages render every country's application window in the same HTML.
    val regional = url == fulbright || url == hopeFund || first(main, "[data-apb-state]").nonEmpty
    val body = if (regional) first(main, "[data-apb-state=west-bank]").getOrElse(
      throw new IllegalArgumentException("No West Bank application guidance"))
    else if (main.id() == "main-content") main
    else first(main, ".field--name-body").getOrElse(throw new IllegalArgumentException("No official programme content"))
    val bodyText = body.text()
    val pageText = if (regional) bodyText else main.text()
    require("(?i)scholarship|fellow|fulbright|hope fund|SGFP".r.findFirstIn(name).nonEmpty, "Reference page is not an individual funding programme")
    val (opening, openText, _) = amideastDate(pageText, amideastOpeningLabel)
    val deadlineLabels = amideastDeadlineLabels.mkString("(?:", "|", ")")
    val (deadline, closeText, confidence) = amideastDate(pageText, deadlineLabels)
    val observedDate = fetchedAt.atOffset(java.time.ZoneOffset.UTC).toLocalDate
    val openingDate = opening.map(value => java.time.LocalDate.parse(value))
    val deadlineDate = deadline.map(value => java.time.LocalDate.parse(value))
    val explicitlyClosed = "(?i)(?:applications?|application period|competition).{0,90}(?:\\bclosed\\b|no longer accepting applications)".r.findFirstIn(pageText).nonEmpty
    val explicitlyOpen = "(?i)(?:applications?\\s+(?:are\\s+)?(?:now\\s+)?open\\b|currently accepting applications|accepting applications now)".r.findFirstIn(pageText).nonEmpty
    val recruiting = regional && pageText.contains("Currently recruiting") &&
      "(?i)\\bis accepting [^.]{0,100}applications until\\b".r.findFirstIn(pageText).nonEmpty && deadlineDate.nonEmpty
    val closed = deadlineDate.exists(_.isBefore(observedDate))
    val dateWindowOpen = openingDate.exists(!_.isAfter(observedDate)) && deadlineDate.exists(!_.isBefore(observedDate))
    val status =
      if (closed) "closed"
      else if (openingDate.exists(_.isAfter(observedDate))) "upcoming"
      else if (explicitlyClosed) "closed"
      else if (dateWindowOpen || explicitlyOpen || recruiting) "open"
      else "unknown"
    val isSgfp = name.toLowerCase(Locale.ROOT).contains("sgfp") || name.toLowerCase(Locale.ROOT).contains("sousou")
    val identityUrl = legacyPaths.get(url).map(hub + "find-a-scholarship/" + _).getOrElse(url)
    val key = sha256(identityUrl).take(20)
    val record = base("amideast-" + key, "amideast", key, name, url, fetchedAt)
    record("title_ar") = if (isSgfp) Str("برنامج سوسو لزملاء الدراسات العليا") else Null
    record("provider") = "Amideast"; record("official_url") = url
    val studyText = if (url == fulbright) text(main.selectFirst("p")) else bodyText
    val placements = """(?i)\bat a U\.S\. university or a top university in Europe or the UK\b""".r
    val destinations = if (url == hopeFund && placements.findFirstIn(studyText).nonEmpty) Seq("GB", "US")
      else amideastDestinations(studyText)
    record("countries") = strings(destinations)
    record("degrees") = strings(degreesIn(studyText.take(900)))
    record("fields") = strings(amideastFields(bodyText))
    record("funding") = (if ("(?i)fully funded|full funding|full scholarships?".r.findFirstIn(bodyText).nonEmpty) "full" else if ("(?i)tuition[- ]gap|supplemental|supplementary|partial funding|supports costs beyond tuition".r.findFirstIn(bodyText).nonEmpty) "partial" else "unknown")
    record("description") = bodyText.take(800); record("eligibility_text") = bodyText.take(2800); record("nationalities") = Arr()
    record("extra_requirements") = Arr()
    record("cycle") = opt(amideastCycle(bodyText)); record("opens_at") = opt(opening); record("deadline") = opt(deadline)
    record("deadline_text") = Seq(openText, closeText).flatten.distinct.mkString("; ")
    record("deadline_confidence") = confidence; record("reported_status") = status
    record("open_evidence") = (if (status != "open") Null else if (dateWindowOpen) Str("date_window") else Str("accepting_applications"))
    record("official_verified_at") = (if (status == "open") Str(fetchedAt.toString) else Null)
    record("identity_resolved") = true
    record("verification_note") = (if (status == "open" && isSgfp) "قراءة مباشرة لإعلان الجهة الرسمية؛ دعم SGFP يسد فجوة الرسوم ولا يعد تمويلًا كاملًا." else if (status == "upcoming") "موعد التقديم لم يبدأ بعد بحسب نافذة التقديم المنشورة." else "")
    Domain.scholarship(record)
  }
  protected def collectAmideast(client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    val index = org.jsoup.Jsoup.parse(client.get(hub), hub)
    val urls = nodes(index, "main a[href]").map(a => a.absUrl("href").takeWhile(_ != '#'))
      .filter(legacyPaths.contains).distinct
    require(urls.nonEmpty, "No West Bank scholarship links found")
    urls.take(limit).flatMap(url => attempt(url, onError)(parseAmideastDetail(client.get(url), url, fetchedAt)))
  }
}
