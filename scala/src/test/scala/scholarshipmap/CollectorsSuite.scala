package scholarshipmap

import java.nio.file.{Files, Paths}
import java.time.Instant
import scholarshipmap.collectors.{Adapters, Json, Normalize, PageClient, PublicClient}
import scala.collection.mutable
import ujson.{Arr, Null, Obj, Str}

class CollectorsSuite extends munit.FunSuite {
  import Json._
  private val root = Paths.get("").toAbsolutePath.normalize()
  private val now = Instant.parse("2026-11-26T12:00:00Z")
  private def fixture(name: String): String = Files.readString(root.resolve("tests/fixtures/" + name))
  private val noErrors: Adapters.OnError = (url, error) => throw new AssertionError(s"Unexpected error $url", error)
  private class Pages(values: Map[String, String]) extends PageClient {
    val visited = mutable.ArrayBuffer.empty[String]
    def get(url: String): String = { visited += url; values.getOrElse(url, throw new IllegalArgumentException(s"Missing fixture $url")) }
  }
  test("Finder reads explicit dates, countries and study level without inventing nationality or verification") {
    val award = Adapters.parseFinderIndex(fixture("finder.html"), now).head
    assertEquals(award("degrees"), Arr("master")); assertEquals(award("countries"), Arr("AE")); assertEquals(award("funding"), Str("full"))
    assertEquals(award("deadline"), Str("2026-11-30")); assertEquals(award("official_verified_at"), Null); assertEquals(award("nationalities"), Arr())
    assertEquals(Instant.parse(award("source_checked_at").str), Instant.parse("2026-10-16T00:00:00Z"))
    val residing = Adapters.parseFinderIndex(fixture("finder.html").replace("Not specified", "Students residing in Lebanon"), now).head
    assertEquals(residing("nationalities"), Arr()); assert(residing("eligibility_text").str.contains("Lebanon"))
  }
  test("IEFA retains recurring deadlines and unknown private official contact") {
    val award = Adapters.parseIefaDetail(fixture("iefa.html"), "https://www.iefa.org/scholarships/3726/MPOWER", now)
    assertEquals(award("countries"), Arr("CA", "US")); assertEquals(award("nationalities"), Arr("*")); assertEquals(award("deadline"), Null)
    assertEquals(award("deadline_confidence"), Str("recurring")); assertEquals(award("official_url"), Null); assertEquals(award("degrees"), Arr("master"))
    val priorQualification = Adapters.parseIefaDetail(fixture("iefa.html").replace("MPOWER MBA Scholarship", "Research award").replace("A scholarship for full-time MBA students.", "Applicants must hold a master's degree."), "https://www.iefa.org/scholarships/3726/MPOWER", now)
    assertEquals(priorQualification("degrees"), Arr())
  }
  test("Finder detail fills a missing deadline and explicitly unrestricted field") {
    val index = fixture("finder.html").replace("30 November 2026", "Unconfirmed")
    val award = Adapters.parseFinderIndex(index, now).head
    val detail = """<article class="detail-card"><dl>
      <dt>Application deadline</dt><dd>15 January 2027 at noon</dd>
      <dt>Deadline timezone</dt><dd>UK time</dd>
      <dt>Fields of study</dt><dd>Any</dd></dl></article>"""
    val result = Adapters.enrichFinderDetail(award, detail)
    assertEquals(result("deadline"), Str("2027-01-15"))
    assertEquals(result("deadline_text"), Str("15 January 2027 at noon · UK time"))
    assertEquals(result("fields"), Arr("all"))
    assertEquals(result("official_verified_at"), Null)
    assertEquals(Adapters.enrichFinderDetail(award, detail.replace("15 January 2027 at noon", "15 January"))("deadline"), Null)
    assertEquals(Adapters.enrichFinderDetail(award, detail.replace("15 January 2027 at noon", "15 January 2027 · 20 March 2027"))("deadline"), Null)
    val iso = detail.replace("15 January 2027 at noon", "2027-01-15T12:30:00Z")
    assertEquals(java.time.OffsetDateTime.parse(Adapters.enrichFinderDetail(award, iso)("deadline").str).toInstant,
      Instant.parse("2027-01-15T12:30:00Z"))
    assertEquals(Adapters.enrichFinderDetail(award, detail.replace("Any", "Not specified"))("fields"), Arr())
  }
  test("Finder retains a matching date with a spaced UTC offset and fills a missing official application route") {
    val index = fixture("finder.html").replace("30 November 2026", "5 January 2027 · GMT +2")
    val original = Adapters.parseFinderIndex(index, now).head
    val missing = Json.merge(original, Obj("official_url" -> Null))
    val detail = """<article class="detail-card"><dl><dt>Deadline</dt><dd>5 January 2027</dd>
      <dt>Deadline timezone</dt><dd>GMT +2</dd></dl>
      <a href="https://www.google.com/search?q=award">Search Google for the official page</a>
      <a href="https://provider.example/apply">Open the official application page</a></article>"""
    val result = Adapters.enrichFinderDetail(missing, detail)
    assertEquals(result("deadline"), Str("2027-01-05"))
    assertEquals(result("deadline_text"), Str("5 January 2027 · GMT +2"))
    assertEquals(result("official_url"), Str("https://provider.example/apply"))
    assertEquals(result("official_verified_at"), Null)
    assertEquals(Adapters.enrichFinderDetail(original, detail)("official_url"), original("official_url"))
    for (link <- Seq("/search", "https://user@provider.example", "https://www.google.com/search?q=award", "javascript:alert(1)")) {
      assertEquals(Adapters.enrichFinderDetail(missing, detail.replace("https://provider.example/apply", link))("official_url"), Null)
    }
    val later = detail.replace("5 January", "6 January")
    assertEquals(Adapters.enrichFinderDetail(missing, later)("deadline"), Null)
  }

  test("Finder keeps contradictory deadlines for review and ignores other cycles and document deadlines") {
    val award = Adapters.parseFinderIndex(fixture("finder.html"), now).head
    val detail = """<article class="detail-card"><dl><dt>Deadline</dt><dd>30 November 2026</dd>
      <dt>Deadline</dt><dd>1 December 2026</dd></dl></article>"""
    val conflict = Adapters.enrichFinderDetail(award, detail)
    assertEquals(conflict("deadline"), Null)
    assertEquals(conflict("deadline_confidence"), Str("unknown"))
    assert(conflict("deadline_text").str.contains("30 November") && conflict("deadline_text").str.contains("1 December"))
    val clockConflict = detail.replace("30 November 2026</dd>", "30 November 2026 at noon</dd>")
      .replace("1 December 2026</dd>", "30 November 2026 at 15:00</dd>")
    assertEquals(Adapters.enrichFinderDetail(award, clockConflict)("deadline_confidence"), Str("unknown"))
    val otherCycle = detail.replace("<dl>", "<dl><dt>Application cycle</dt><dd>2028 intake</dd>")
    assertEquals(Adapters.enrichFinderDetail(award, otherCycle), award)
    val index = fixture("finder.html").replace("30 November 2026", "Unconfirmed")
      .replace("</dl>", "<dt>Fields of study</dt><dd>Engineering</dd></dl>")
    val incomplete = Adapters.parseFinderIndex(index, now).head
    val documentOnly = Adapters.enrichFinderDetail(incomplete, "<dl><dt>Document deadline</dt><dd>1 May 2027</dd></dl>")
    assertEquals(documentOnly("deadline"), Null)
    assertEquals(documentOnly("fields"), Arr("engineering"))
  }
  test("normalization preserves estimated, absent year, explicit GPA scales and postdoctoral distinctions") {
    assertEquals(Normalize.parseDeadline("Usually October (estimated)"), (None, "estimated"))
    assertEquals(Normalize.parseDeadline("July 31"), (None, "recurring"))
    assertEquals(Normalize.parseDeadline("30 February 2027"), (None, "unknown"))
    assertEquals(Normalize.parseDeadline("2026-12-01Tgarbage"), (None, "unknown"))
    assertEquals(Normalize.parseDeadline("November 30, 2026"), (Some("2026-11-30"), "confirmed"))
    assertEquals(Normalize.parseDeadline("December 14, 2026 at 12:00 PM CET"), (Some("2026-12-14"), "confirmed"))
    assertEquals(Normalize.parseDeadline("14 December 2026 at noon (CET)"), (Some("2026-12-14"), "confirmed"))
    assertEquals(Normalize.fieldsIn("Technology and computer science"), Seq("computer_science", "technology"))
    assertEquals(Normalize.extractGpa("minimum CGPA 3.0 on a 4.0 scale or equivalent"), (Some(3.0), Some(4.0)))
    assertEquals(Normalize.extractGpa("GPA 3.0 required"), (None, None))
    assertEquals(Normalize.degreesIn("Postdoctoral fellowship"), Seq("postdoc")); assertEquals(Normalize.degreesIn("Post-doctoral fellowship"), Seq("postdoc"))
    assertEquals(Normalize.countriesIn("United Arab Emirates, Canada, United States and Palestine"), Seq("AE", "CA", "PS", "US"))
  }
  test("Finder follows real Next pagination and Arabic titles and detail enrichment") {
    val detail = "<article class='detail-card'><dl><dt>Fields of study</dt><dd>Computer science</dd><dt>Host institution</dt><dd>Alpha University</dd></dl><section class='action-panel'>Minimum GPA 3.0 / 4.0</section></article>"
    val pages = new Pages(Map(
      Adapters.finderBase + "/lite" -> (fixture("finder.html") + "<a href='/lite?page=2'>Next</a>"),
      Adapters.finderBase + "/ar/lite" -> "<article class='item'><h2><a href='/s/3961'>منحة الدراسات العليا</a></h2></article>",
      Adapters.finderBase + "/s/3961" -> detail,
      Adapters.finderBase + "/lite?page=2" -> fixture("finder.html").replace("3961", "3962"),
      Adapters.finderBase + "/ar/lite?page=2" -> "", Adapters.finderBase + "/s/3962" -> detail))
    val awards = Adapters.collect("finder", root, pages, 2, now, noErrors)
    assertEquals(awards.map(_("id").str), Seq("finder-3961", "finder-3962")); assertEquals(awards.head("title_ar"), Str("منحة الدراسات العليا"))
    assertEquals(awards.head("provider"), Str("Alpha University")); assertEquals(awards.head("fields"), Arr("computer_science")); assertEquals(awards.head("minimum_gpa"), ujson.Num(3))
    assert(pages.visited.contains(Adapters.finderBase + "/lite?page=2"))
  }
  test("IEFA follows pager, deduplicates awards and stays bounded") {
    val listing = "<a href='/scholarships/3726/a'>Award</a><a href='/scholarships/3726/a'>Again</a><li class='pager-next'><a href='/scholarships?page=2'>next</a></li>"
    val pages = new Pages(Map(Adapters.iefaBase + "/scholarships" -> listing, Adapters.iefaBase + "/scholarships/3726/a" -> fixture("iefa.html"), Adapters.iefaBase + "/scholarships?page=2" -> "<a href='/scholarships/3727/b'>Award</a>", Adapters.iefaBase + "/scholarships/3727/b" -> fixture("iefa.html")))
    val awards = Adapters.collect("iefa", root, pages, 2, now, noErrors)
    assertEquals(awards.map(_("id").str), Seq("iefa-3726", "iefa-3727")); assertEquals(pages.visited.count(_.endsWith("/3726/a")), 1)
  }
  private val scholarpal = """<main><h1>Award</h1><script type="application/ld+json">{"@type":"EducationalOccupationalProgram","name":"Alpha Masters","occupationalCategory":"Master","description":"Full funding for students","offers":{"description":"Fully funded"}}</script><p>Country</p><p>Germany</p><p data-testid="detail-institution">Alpha University</p><p data-testid="detail-deadline" data-deadline-state="estimated">30 November 2026</p><a href="https://alpha.example/award">Apply on official website</a></main>"""
  test("ScholarPal uses public structured identities and honors unconfirmed source deadline state") {
    val award = Adapters.parseScholarpalDetail(scholarpal, "https://scholarpal.io/scholarships/alpha", now)
    assertEquals(award("id"), Str("scholarpal-" + sha256("alpha").take(24))); assertEquals(award("countries"), Arr("DE")); assertEquals(award("deadline"), Null)
    assertEquals(award("deadline_confidence"), Str("estimated")); assertEquals(award("official_url"), Str("https://alpha.example/award"))
    val index = """<script type="application/ld+json">[{"@type":"CollectionPage","itemListElement":[{"url":"https://scholarpal.io/scholarships/alpha"},{"url":"https://evil.example/scholarships/private"},{"url":"https://scholarpal.io/scholarships/alpha"}]}]</script>"""
    assertEquals(Adapters.parseScholarpalIndex(index), Seq("https://scholarpal.io/scholarships/alpha"))
  }
  private def currentScholarPal(state: String, label: String): Obj = {
    val html = s"""<main><script type="application/ld+json">{"@type":"EducationalOccupationalProgram",
      "name":"Example scholarship","provider":{"@type":"Organization","name":"Example College"}}</script>
      <p data-testid="detail-deadline" data-deadline-state="$state">$label
      <span data-testid="detail-deadline-provenance">Official page checked Dec 6, 2026</span></p>
      <a href="https://college.example/apply">Apply on the official site</a></main>"""
    Adapters.parseScholarpalDetail(html, "https://scholarpal.io/scholarships/example", now)
  }
  test("ScholarPal reads the programme provider, application link and closing date independently of check dates") {
    val r = currentScholarPal("dated", "Closes Jan 4, 2027")
    assertEquals(r("deadline"), Str("2027-01-04"))
    assertEquals(r("deadline_text"), Str("Closes Jan 4, 2027"))
    assertEquals(r("provider"), Str("Example College"))
    assertEquals(r("official_url"), Str("https://college.example/apply"))
    assertEquals(r("official_verified_at"), Null)
    assertEquals(Catalog.applicationState(r, now), "unverified")
  }
  test("ScholarPal keeps prior closures and uncertain future estimates out of verified open results") {
    val past = currentScholarPal("closed_next", "Closed Dec 7, 2026. Next deadline usually around Dec 2027")
    assertEquals(past("deadline"), Str("2026-12-07"))
    assertEquals(past("reported_status"), Str("closed"))
    for ((state, label) <- Seq("unconfirmed" -> "Closes Jan 4, 2027", "estimated" -> "Closes Jan 4, 2027",
      "rolling" -> "Rolling", "open_no_deadline" -> "Open now, closing date not posted")) {
      val r = currentScholarPal(state, label)
      assertEquals(r("deadline"), Null)
      assertEquals(Catalog.applicationState(r, now), "unverified")
    }
  }

  test("ScholarPal discovery deduplicates across public indexes and reports a failed index") {
    val index = """<script type="application/ld+json">{"@type":"CollectionPage","itemListElement":[{"url":"https://scholarpal.io/scholarships/alpha"}]}</script>"""
    val pages = new Pages(Map(Adapters.scholarpalBase + "/scholarships-for-palestinians" -> index, Adapters.scholarpalBase + "/scholarships/fully-funded" -> index, Adapters.scholarpalBase + "/scholarships/alpha" -> scholarpal))
    val errors = mutable.ArrayBuffer.empty[String]
    val records = Adapters.collect("scholarpal", root, pages, 2, now, (url, _) => errors += url)
    assertEquals(records.size, 1); assertEquals(pages.visited.count(_.endsWith("/scholarships/alpha")), 1)
    assertEquals(errors.toSeq, Seq(Adapters.scholarpalBase + "/scholarships/deadlines/next-30-days"))
  }
  private val scholars = """<div class="band-in"><h1>Graduate Scholarships</h1></div><dl class="facts"><div><dt>Offered by</dt><dd>Alpha University</dd></div><div><dt>Study in</dt><dd>United States</dd></div><div><dt>Degree</dt><dd>Masters</dd></div><div><dt>Deadline</dt><dd>1 December 2026</dd></div></dl><main><article class="entry-scholarship post-123"><p>Brief Description:</p><p>Study award</p><p>Level/Field(s) of Study:</p><p>Any field</p><p>Scholarship value/inclusions:</p><p>Full scholarships cover tuition and living costs</p><p>Application instructions:</p><p>Apply to the programme</p><p>Official scholarship website: <a href="https://alpha.example/award">Website</a></p></article></main>"""
  test("Scholars4dev reads individual awards and distinguishes ambiguous funding deadlines") {
    val award = Adapters.parseScholars4devDetail(scholars, "https://www.scholars4dev.com/123/award/", now)
    assertEquals(award("id"), Str("scholars4dev-123")); assertEquals(award("funding"), Str("full")); assertEquals(award("fields"), Arr("all")); assertEquals(award("deadline"), Str("2026-12-01"))
    val ambiguous = Adapters.parseScholars4devDetail(scholars.replace("Masters", "Masters and PhD").replace("1 December 2026", "1 December 2026 / 2 January 2027"), "https://www.scholars4dev.com/123/award/", now)
    assertEquals(ambiguous("deadline"), Null); assertEquals(ambiguous("deadline_confidence"), Str("unknown"))
    intercept[IllegalArgumentException](Adapters.parseScholars4devDetail("<h1>Ten scholarship options</h1>", "https://www.scholars4dev.com/lists", now))
  }
  test("Scholars4dev follows two public pages, deduplicates cards and excludes failed listicle details") {
    val first = "<main><article class='row-scholarship'><h2 class='row-title'><a href='/123/a/'>A</a></h2></article></main><nav class='pages'><a class='next' href='/page/2/'>Next</a></nav>"
    val second = "<main><article class='row-scholarship'><h2 class='row-title'><a href='/123/a/'>A</a></h2></article><article class='row-scholarship'><h2 class='row-title'><a href='/124/b/'>B</a></h2></article><article class='row-scholarship'><h2 class='row-title'><a href='/125/list/'>List</a></h2></article></main><nav class='pages'><a class='next' href='/page/3/'>Next</a></nav>"
    val pages = new Pages(Map(Adapters.scholars4devBase + "/" -> first, Adapters.scholars4devBase + "/page/2/" -> second, Adapters.scholars4devBase + "/123/a/" -> scholars, Adapters.scholars4devBase + "/124/b/" -> scholars.replace("post-123", "post-124"), Adapters.scholars4devBase + "/125/list/" -> "<h1>Listicle</h1>"))
    val errors = mutable.ArrayBuffer.empty[String]; val records = Adapters.collect("scholars4dev", root, pages, 10, now, (url, _) => errors += url)
    assertEquals(records.map(_("id").str), Seq("scholars4dev-123", "scholars4dev-124")); assertEquals(pages.visited.count(_.endsWith("/123/a/")), 1)
    assert(!pages.visited.contains(Adapters.scholars4devBase + "/page/3/")); assertEquals(errors.toSeq, Seq(Adapters.scholars4devBase + "/125/list/"))
  }
  test("Amideast derives upcoming, open and closed states from the published application window") {
    val html = fixture("amideast-sgfp.html")
    val upcoming = Adapters.parseAmideastDetail(html, Adapters.sgfp, now)
    assertEquals(upcoming("countries"), Arr("GB", "US")); assertEquals(upcoming("degrees"), Arr("master", "phd")); assertEquals(upcoming("funding"), Str("partial")); assertEquals(upcoming("cycle"), Str("Fall 2027"))
    assertEquals(upcoming("opens_at"), Str("2027-01-15")); assertEquals(upcoming("deadline"), Str("2027-04-15")); assertEquals(upcoming("reported_status"), Str("upcoming"))
    assertEquals(upcoming("open_evidence"), Null); assertEquals(upcoming("official_verified_at"), Null)
    assertEquals(upcoming("deadline_text"), Str("January 15, 2027; April 15, 2027"))

    // Exercise a displayed time as a parser edge case; the live SGFP announcement has date-only values.
    val timed = Adapters.parseAmideastDetail(html.replace("April 15, 2027", "April 15, 2027 at 12:00 PM (EST)"), Adapters.sgfp, now)
    assertEquals(timed("deadline"), Str("2027-04-15")); assert(timed("deadline_text").str.contains("12:00 PM (EST)"))

    val open = Adapters.parseAmideastDetail(html, Adapters.sgfp, Instant.parse("2027-02-01T12:00:00Z"))
    assertEquals(open("reported_status"), Str("open")); assertEquals(open("open_evidence"), Str("date_window")); assert(open("official_verified_at") != Null)

    val closed = Adapters.parseAmideastDetail(html, Adapters.sgfp, Instant.parse("2027-04-16T12:00:00Z"))
    assertEquals(closed("reported_status"), Str("closed")); assertEquals(closed("official_verified_at"), Null); assertEquals(closed("open_evidence"), Null)
  }
  test("Amideast leaves an unpublished deadline and undeclared study fields empty") {
    val award = Adapters.parseAmideastDetail(fixture("amideast-no-deadline.html"), "https://www.amideast.org/west-bank/ireland-test", now)
    assertEquals(award("deadline"), Null); assertEquals(award("deadline_confidence"), Str("unknown")); assertEquals(award("opens_at"), Null)
    assertEquals(award("countries"), Arr("IE")); assertEquals(award("degrees"), Arr("master")); assertEquals(award("fields"), Arr())
  }
  test("Amideast leaves conflicting deadline alternatives unconfirmed") {
    val award = Adapters.parseAmideastDetail(fixture("amideast-ambiguous-deadline.html"), "https://www.amideast.org/west-bank/ambiguous-test", now)
    assertEquals(award("deadline"), Null); assertEquals(award("deadline_confidence"), Str("unknown"))
  }
  test("Amideast finds a rolling application cutoff and closed banner outside the body text") {
    val html = """<main id="content"><div class="status">Application Closed on June 20, 2026.</div><h1 class="page-title">Hope Fund - Supplemental</h1><div class="field--name-body"><p>Applications are accepted on a rolling basis until June 20, 2026, as long as funds are available.</p><p>Eligible students start undergraduate study in Fall 2026.</p></div></main>"""
    val award = Adapters.parseAmideastDetail(html, "https://www.amideast.org/west-bank/hope-fund-supplemental", now)
    assertEquals(award("deadline"), Str("2026-06-20")); assert(award("deadline_text").str.contains("June 20, 2026"))
    assertEquals(award("cycle"), Str("Fall 2026")); assertEquals(award("degrees"), Arr("bachelor")); assertEquals(award("reported_status"), Str("closed"))
  }
  test("Amideast extracts the closed cycle and full funding declared on the programme page") {
    val html = """<main id="content"><div class="status">Application closed</div><h1 class="page-title">Ireland-Palestine Scholarship Programme</h1><div class="field--name-body"><p>IPSP 2027-28 application closed on October 20, 2026.</p><p>Thirty full scholarships are offered for one-year Master’s-level programmes in Ireland for the 2027-2028 academic year. Ireland Fellows Programme awards are fully funded.</p></div></main>"""
    val award = Adapters.parseAmideastDetail(html, "https://www.amideast.org/west-bank/ireland-palestine-scholarship-programme", now)
    assertEquals(award("deadline"), Str("2026-10-20")); assertEquals(award("reported_status"), Str("closed"))
    assertEquals(award("cycle"), Str("2027-2028")); assertEquals(award("funding"), Str("full")); assertEquals(award("degrees"), Arr("master"))
  }
  test("Amideast marks a single yearless deadline as recurring without inventing its year") {
    val html = "<main id='content'><h1 class='page-title'>Graduate Scholarship Programme</h1><div class='field--name-body'>Application deadline: July 31.</div></main>"
    val award = Adapters.parseAmideastDetail(html, "https://www.amideast.org/west-bank/recurring-test", now)
    assertEquals(award("deadline"), Null); assertEquals(award("deadline_confidence"), Str("recurring"))
  }
  test("Amideast extracts only study fields explicitly declared by the page") {
    val award = Adapters.parseAmideastDetail(fixture("amideast-explicit-fields.html"), "https://www.amideast.org/west-bank/fulbright-test", now)
    assertEquals(award("fields").arr.map(_.str).toSet, Set("arts", "social_sciences", "natural_sciences", "technology", "engineering"))
    assert(!award("fields").arr.exists(_.str == "medicine")); assert(award("eligibility_text").str.toLowerCase.contains("clinical studies"))
  }
  test("Amideast follows current programme links once and preserves the original record IDs") {
    val hub = Adapters.amideastBase + "/west-bank/"
    val sgfp = hub + "sousou-graduate-fellows-program-sgfp/"
    val hope = Adapters.amideastBase + "/hope-fund/?country=west-bank"
    val fulbright = Adapters.amideastBase + "/fulbright/?country=west-bank"
    val ireland = hub + "ireland-palestine-scholarship-programme/"
    val pages = new Pages(Map(
      hub -> s"""<main id="main-content"><a href="$sgfp">Details</a><a href="$sgfp">SGFP</a>
        <a href="$hope">Hope Fund</a><a href="$fulbright#country">Fulbright</a>
        <a href="$ireland">Ireland</a><a href="tel:+970">Call</a><a href="/hope-fund/?country=lebanon">Lebanon</a></main>""",
      sgfp -> """<main id="main-content"><h1>Sousou Graduate Fellows Program (SGFP)</h1>
        <p>Applications currently closed. The application will open on January 15, 2027.</p>
        <p>Tuition-gap support. Opens: January 15, 2027 Closes: April 15, 2027</p></main>""",
      hope -> """<main id="main-content"><h1>Hope Fund</h1>
        <div data-apb-state="jordan">Applications closed.</div>
        <div data-apb-state="lebanon">Deadline to apply: December 20, 2026</div>
        <div data-apb-state="west-bank">Currently recruiting. Amideast West Bank is accepting Hope Fund applications
        until May 20, 2027. Fall 2027 undergraduate admission at a U.S. university or a top university in Europe or the UK. Deadline to apply: May 20, 2027</div></main>""",
      fulbright -> """<main id="main-content"><p>Graduate study in the United States</p>
        <h1>Fulbright Foreign Student Program</h1><div data-apb-state="west-bank">Applications closed.
        Hold a bachelor's degree.</div><div data-apb-state="jordan">Applications are open.</div></main>""",
      ireland -> """<main id="main-content"><h1>Ireland-Palestine Scholarship Programme</h1>
        <p>Applications for the 2027-28 cycle closed on October 20, 2026.</p>
        <p>Deadline 20 Oct 2026, 23:59</p><p>Master’s degree programs in Ireland for applicants living in Palestine.</p></main>"""))
    val byUrl = Adapters.collect("amideast", root, pages, 10, now, noErrors).map(r => r("source_url").str -> r).toMap
    assertEquals(pages.visited.size, 5)
    assertEquals(byUrl(sgfp)("id"), Str("amideast-2652624957f7af8343e0"))
    assertEquals(byUrl(sgfp)("reported_status"), Str("upcoming"))
    assertEquals(byUrl(sgfp)("deadline"), Str("2027-04-15"))
    assertEquals(byUrl(hope)("id"), Str("amideast-e6d674cd1c35c70f4b35"))
    assertEquals(byUrl(hope)("deadline"), Str("2027-05-20"))
    assertEquals(byUrl(hope)("countries"), Arr("GB", "US"))
    assertEquals(byUrl(hope)("reported_status"), Str("open"))
    assertEquals(byUrl(fulbright)("reported_status"), Str("closed"))
    assertEquals(byUrl(fulbright)("countries"), Arr("US"))
    assertEquals(byUrl(fulbright)("degrees"), Arr())
    assertEquals(byUrl(ireland)("countries"), Arr("IE"))
    assertEquals(byUrl(ireland)("cycle"), Str("2027-2028"))
    assertEquals(byUrl(ireland)("deadline"), Str("2026-10-20"))
  }
  test("Amideast rejects missing West Bank guidance and does not infer an open call from a link") {
    val url = Adapters.amideastBase + "/hope-fund/?country=west-bank"
    val html = """<main id="main-content"><h1>Hope Fund</h1>
      <div data-apb-state="jordan">Applications open until May 20, 2027.</div></main>"""
    intercept[IllegalArgumentException](Adapters.parseAmideastDetail(html, url, now))
    val local = html.replace("jordan", "west-bank").replace("Applications open until", "Open application form. Deadline:")
    assertEquals(Adapters.parseAmideastDetail(local, url, now)("official_verified_at"), Null)
  }
  test("Amideast discovers individual programmes and retains older closed calls without an invented opening") {
    val html = "<main id='content'><h1 class='page-title'>Fulbright Scholarship</h1><div class='field--name-body'>Graduate study in the United States. Applications closed on May 1, 2025.</div></main>"
    val ireland = Adapters.amideastBase + "/west-bank/ireland-palestine-scholarship-programme/"
    val hub = s"""<main><a href="${Adapters.sgfp}">SGFP</a><a href="$ireland">Ireland</a></main>"""
    val pages = new Pages(Map(Adapters.sgfp -> html, Adapters.amideastBase + "/west-bank/" -> hub, ireland -> html))
    val records = Adapters.collect("amideast", root, pages, 10, now, noErrors)
    assertEquals(records.size, 2); records.foreach { record => assertEquals(record("reported_status"), Str("closed")); assertEquals(record("deadline"), Str("2025-05-01")); assertEquals(record("official_verified_at"), Null); assertEquals(record("opens_at"), Null) }
  }
  test("robots use specific agent policy, longest rule, allow tie, wildcard and crawl delay") {
    val rules = PublicClient.Robots.parse("User-agent: *\nDisallow: /private\nAllow: /private/public\nDisallow: /x*secret$\nCrawl-delay: 2\n")
    assert(!rules.allows("/private/a")); assert(rules.allows("/private/public/a")); assert(!rules.allows("/x/a/secret")); assertEquals(rules.delay, 2.0)
    val specific = PublicClient.Robots.parse("User-agent: *\nDisallow: /\nUser-agent: ScholarshipMapCourseProject\nAllow: /\nDisallow: /a\nAllow: /a\n")
    assert(specific.allows("/a")); assert(specific.allows("/b"))
    intercept[IllegalArgumentException](new PublicClient(Seq("example.org"), 0).get("http://example.org/a"))
    intercept[IllegalArgumentException](new PublicClient(Seq("example.org"), 0).get("https://other.example/a"))
  }
  test("HTTP URI encoding handles legacy IEFA quotes without rewriting source identities or valid query escapes") {
    val original = "https://www.iefa.org/scholarships/3682/CouponBirds_\"Help_to_Save\"_Scholarship"
    assertEquals(PublicClient.requestUri(original).toString, "https://www.iefa.org/scholarships/3682/CouponBirds_%22Help_to_Save%22_Scholarship")
    assertEquals(PublicClient.requestUri("https://example.org/a b?q=x%20y&next=%2Fsome%3Fa%3Db#frag").toString, "https://example.org/a%20b?q=x%20y&next=%2Fsome%3Fa%3Db#frag")
    assertEquals(PublicClient.requestUri("https://example.org/é?q=100%").toString, "https://example.org/%C3%A9?q=100%25")
    val pages = new Pages(Map(Adapters.iefaBase + "/scholarships" -> "<a href='/scholarships/3682/CouponBirds_&quot;Help_to_Save&quot;_Scholarship'>Award</a>", original -> fixture("iefa.html")))
    val result = Adapters.collect("iefa", root, pages, 1, now, noErrors).head
    assertEquals(result("source_url"), Str(original)); assertEquals(result("id"), Str("iefa-3682"))
  }
  private class MemoryStore extends Collectors.Store {
    val hashes = mutable.Map.empty[String, String]; val runs = mutable.ArrayBuffer.empty[Obj]; val events = mutable.ArrayBuffer.empty[Obj]
    def priorHash(key: String): Option[String] = hashes.get(key)
    def saveHash(key: String, digest: String, at: Instant): Unit = hashes(key) = digest
    def saveRun(source: String, summary: Obj): Unit = runs += summary
    def applyEvent(event: Obj): Unit = events += event
  }
  test("orchestration publishes changed records only, saves source states and exports source snapshot") {
    val temp = Files.createTempDirectory("scala-collector-run-"); Files.createDirectories(temp.resolve("data")); val config = Settings(root = temp)
    val store = new MemoryStore; val snapshot = temp.resolve("snapshot.jsonl")
    def client(source: String): PageClient = new Pages(Map(Adapters.iefaBase + "/scholarships" -> "<a href='/scholarships/3726/a'>a</a>", Adapters.iefaBase + "/scholarships/3726/a" -> fixture("iefa.html")))
    def run(): ujson.Value = Collectors.collectUsing(config, Seq("iefa"), Some(1), "mongo", Some(snapshot.toString), store, None, client, () => new Pages(Map.empty), identity)
    val first = run(); assertEquals(first(0)("published"), ujson.Num(1)); assertEquals(store.events.size, 1); assertEquals(store.events.head("mode"), Str("import"))
    val second = run(); assertEquals(second(0)("unchanged"), ujson.Num(1)); assertEquals(store.events.size, 1); assertEquals(store.runs.map(_("status").str).toSeq, Seq("running", "ok", "running", "ok"))
    assertEquals(Files.readAllLines(snapshot).size(), 1)
  }
  test("ScholarPal records a deferred official check separately from skipped source pages") {
    val temp = Files.createTempDirectory("scala-deferred-check-")
    val config = Settings(root = temp)
    Files.createDirectories(temp.resolve("data"))
    val rule = Obj("url" -> "https://college.example/apply", "match" -> Obj("title" -> "Alpha Masters"),
      "patterns" -> Arr("Alpha Masters applications open"))
    val id = "scholarpal-" + sha256("alpha").take(24)
    Files.writeString(temp.resolve("data/verification-rules.json"), Obj(id -> rule).render())
    val index = """<script type="application/ld+json">{"@type":"CollectionPage","itemListElement":[{"url":"https://scholarpal.io/scholarships/alpha"}]}</script>"""
    val pages = new Pages(Map(Adapters.scholarpalBase + "/scholarships-for-palestinians" -> index,
      Adapters.scholarpalBase + "/scholarships/fully-funded" -> index,
      Adapters.scholarpalBase + "/scholarships/deadlines/next-30-days" -> index,
      Adapters.scholarpalBase + "/scholarships/alpha" -> scholarpal))
    val store = new MemoryStore
    val limited = new PageClient { def get(url: String): String = throw new PublicClient.RateLimited(url) }
    def run(client: PageClient, verifier: PageClient): ujson.Value =
      Collectors.collectUsing(config, Seq("scholarpal"), Some(1), "mongo", None, store, None, _ => client, () => verifier, identity)(0)
    val result = run(pages, limited)
    assertEquals(result("status"), Str("ok"))
    assertEquals(result("verification_deferred"), ujson.Num(1))
    assertEquals(result("records"), ujson.Num(1))
    assertEquals(store.events.head("scholarship")("official_verified_at"), Null)
    val failing = run(pages, new Pages(Map.empty))
    assertEquals(failing("status"), Str("partial"))
    val recovered = run(pages, new Pages(Map(rule("url").str -> "<main>Alpha Masters applications open</main>")))
    assertEquals(recovered("verification_deferred"), ujson.Num(0))
    assert(store.events.last("scholarship")("official_verified_at") != Null)
    intercept[IllegalStateException](run(limited, pages))
    assertEquals(store.runs.last("status"), Str("error"))
  }

  test("failed broker ack leaves change state untouched and records failure") {
    val temp = Files.createTempDirectory("scala-collector-failure-"); val store = new MemoryStore
    val publisher = new Collectors.Publisher { def publish(key: String, event: Obj): Unit = throw new java.io.IOException("broker unavailable") }
    val client = new Pages(Map(Adapters.iefaBase + "/scholarships" -> "<a href='/scholarships/3726/a'>a</a>", Adapters.iefaBase + "/scholarships/3726/a" -> fixture("iefa.html")))
    intercept[IllegalStateException](Collectors.collectUsing(Settings(root = temp), Seq("iefa"), Some(1), "kafka", None, store, Some(publisher), _ => client, () => new Pages(Map.empty), identity))
    assertEquals(store.hashes.size, 0); assertEquals(store.runs.last("status"), Str("error")); assert(store.runs.last("error").str.contains("broker unavailable"))
  }
  test("failed detail requests retain index facts and make source status partial") {
    val temp = Files.createTempDirectory("scala-collector-partial-"); val store = new MemoryStore
    val pages = new Pages(Map(Adapters.finderBase + "/lite" -> fixture("finder.html"), Adapters.finderBase + "/ar/lite" -> ""))
    val results = Collectors.collectUsing(Settings(root = temp), Seq("finder"), Some(1), "mongo", None, store, None, _ => pages, () => new Pages(Map.empty), identity)
    assertEquals(results(0)("status"), Str("partial")); assertEquals(results(0)("errors").arr.size, 1); assertEquals(store.events.head("scholarship")("fields"), Arr())
    assertEquals(store.events.head("scholarship")("deadline"), Str("2026-11-30"))
  }
}
