package scholarshipmap

import java.time.Instant
import scholarshipmap.collectors.{AwardPages, FallbackRefresh, Json, PageClient}
import ujson.{Arr, Null, Obj, Str}

class FallbackRefreshSuite extends munit.FunSuite {
  private val now = Instant.parse("2026-12-26T12:00:00Z")
  private val url = "https://example.org/scholarship"
  private def row = Obj("id" -> "finder-42", "source_id" -> "finder", "source_record_id" -> "42",
    "title" -> "Engineering Scholarship", "cycle" -> "2027", "deadline" -> "2027-01-18",
    "source_url" -> "https://finder.example.org/42", "official_url" -> url, "identity_resolved" -> true,
    "deadline_confidence" -> "confirmed", "application_state" -> "unverified",
    "official_verified_at" -> "2026-12-20T12:00:00Z", "reported_status" -> "open",
    "open_evidence" -> "accepting_applications", "fetched_at" -> "2026-12-19T00:00:00Z")
  private def rules = Obj("finder-42" -> Obj("url" -> url,
    "match" -> Obj("cycle" -> "2027", "title" -> "Engineering Scholarship", "deadline" -> "2027-01-18"),
    "patterns" -> Arr("Engineering Scholarship", "Applications open", "18 January 2027")))
  private val open = "<main>Engineering Scholarship. Applications open through 18 January 2027.</main>"
  private def run(record: Obj, html: => String, expected: String = url) =
    FallbackRefresh.refresh(Seq(record), rules, new PageClient {
      def get(address: String): String = { assertEquals(address, expected); html }
    }, () => now)

  test("fresh official proof renews a badge without changing when the aggregator was read") {
    val record = row
    val changed = run(record, open).updates.head
    assertEquals(changed("official_verified_at"), Str(now.toString))
    assertEquals(changed("fetched_at"), record("fetched_at"))
    assertEquals(Catalog.applicationState(changed, now.plusSeconds(7 * 86400)), "open")
    assertEquals(Catalog.applicationState(changed, now.plusSeconds(7 * 86400 + 1)), "unverified")
  }

  test("inaccessible evidence ages normally, while a contradiction removes verification") {
    val inaccessible = run(row, throw new java.io.IOException("unavailable"))
    assertEquals(inaccessible.updates.size, 0)
    assertEquals(inaccessible.failed, 1)
    val closed = run(row, open + "<p>Applications are closed.</p>").updates.head
    assertEquals(closed("official_verified_at"), Null)
    assertEquals(closed("open_evidence"), Null)
  }

  test("unknown sources, changed intakes and past deadlines cannot renew old evidence") {
    for (change <- Seq(Obj("title" -> "Other"), Obj("deadline" -> "2026-12-21"),
        Obj("cycle" -> "2028"), Obj("id" -> "other", "title" -> "Other"))) {
      assertEquals(run(Json.merge(row, change), fail("unexpected request")).updates.size, 0)
    }
  }

  test("an explicitly reviewed second source can receive its first scheduled check") {
    val second = Json.merge(row, Obj("id" -> "other-1", "title" -> "International Engineering",
      "official_verified_at" -> Null, "official_url" -> "https://untrusted.example.org"))
    val known = rules
    assertEquals(FallbackRefresh.reviewedUrl(second, known), None)
    known("finder-42")("listings") = Arr(Obj("title" -> second("title"), "cycle" -> "2027", "deadline" -> "2027-01-18"))
    assertEquals(FallbackRefresh.reviewedUrl(second, known), Some(url))
    assertEquals(FallbackRefresh.reviewedUrl(Json.merge(second, Obj("cycle" -> "2028")), known), None)
  }

  test("direct award adapters require the original award and intake") {
    val page = AwardPages.byId("bristol")
    val item = Json.merge(row, Obj("source_id" -> "bristol", "source_record_id" -> "award",
      "id" -> "bristol-award", "cycle" -> "September 2027", "source_url" -> page.url, "official_url" -> page.url,
      "title" -> page.title, "deadline" -> "2027-03-19T13:00Z"))
    val html = """<main><h1>Think Big</h1><p>Think Big Scholarship applications for September 2027 entry are open.</p>
      <p>Funding towards tuition fees for an eligible course.</p><p>Application deadline is 19 March 2027 at 1pm UK time.</p></main>"""
    assertEquals(run(item, html, page.url).updates.head("official_verified_at"), Str(now.toString))
    val next = run(item, html.replace("2027", "2028"), page.url).updates.head
    assertEquals(next("cycle"), item("cycle"))
    assertEquals(next("official_verified_at"), Null)
  }

  // Exercise the dated review as it appears after curation, without depending on a moving Git snapshot.
  private def renew(id: String, evidence: Seq[String], changes: Seq[(Int, String, String)]): Unit = {
    val root = java.nio.file.Paths.get("")
    val known = scholarshipmap.collectors.Verification.rules(root)
    val selector = ujson.read(java.nio.file.Files.readString(root.resolve("data/curation.json")))(id)("_match")
    val raw = Json.merge(Obj.from(selector.obj), Obj("id" -> id, "source_id" -> id.takeWhile(_ != '-'),
      "source_record_id" -> id, "source_url" -> "https://example.org/awards", "verification_note" -> "",
      "fetched_at" -> now.toString))
    val dated = Enrichment.curate(Domain.scholarship(raw), root)
    val checkTime = Instant.parse("2026-12-31T04:25:00Z")
    assertEquals(FallbackRefresh.reviewedUrl(dated, known), Some(dated("official_url").str))
    val rule = known(id)
    val urls = rule("url").str +: Json.arr(rule, "supporting_pages").map(_("url").str)
    assertEquals(urls.size, evidence.size)
    def check(pages: Seq[String], listing: Obj = dated, at: Instant = checkTime) =
      FallbackRefresh.refresh(Seq(listing), known, new PageClient {
        def get(address: String): String = {
          val body = pages(urls.indexOf(address))
          if (body.isEmpty) throw new java.io.IOException("Unavailable")
          "<main>" + body + "</main>"
        }
      }, () => at)
    val result = check(evidence)
    assertEquals(result.failed, 0)
    val fresh = result.updates.head
    assertEquals(fresh("official_verified_at"), Str(checkTime.toString))
    assertEquals(Catalog.applicationState(fresh, checkTime), "open")
    for (key <- Seq("fetched_at", "deadline", "deadline_text", "deadline_timezone", "open_evidence", "opens_at"))
      assertEquals(fresh(key), dated(key), key)
    assertEquals("[0-9a-f]{64}".r.findAllIn(fresh("verification_note").str).size, urls.size)
    assert(check(evidence, fresh, checkTime.plusSeconds(60)).updates.nonEmpty)
    assert(check(evidence, fresh, Catalog.deadlineSortKey(fresh).plusSeconds(1)).updates.isEmpty)
    for ((key, value) <- Seq("deadline" -> "2027-03-07", "cycle" -> "2028", "official_url" -> "https://example.org/other"))
      assert(check(evidence, Json.merge(dated, Obj(key -> value))).updates.isEmpty, key)
    for (i <- evidence.indices) {
      val outage = check(evidence.updated(i, ""))
      assertEquals(outage.failed, 1)
      assert(outage.updates.isEmpty)
      val challenge = check(evidence.updated(i, """<script src="/_Incapsula_Resource?challenge"></script>"""))
      assertEquals(challenge.failed, 1)
      assert(challenge.updates.isEmpty)
      val closed = check(evidence.updated(i, evidence(i) + " Applications are closed."))
      assertEquals(closed.updates.head("official_verified_at"), Null)
    }
    for ((index, term, changed) <- changes) {
      assert(evidence(index).contains(term), term)
      val mismatch = check(evidence.updated(index, evidence(index).replace(term, changed)))
      assertEquals(mismatch.updates.head("official_verified_at"), Null, term)
    }
  }

  test("Bard renewal requires PIESC eligibility, the fall event and the joint aid deadline") {
    renew("finder-6443", Seq(
      "By submitting a financial aid application, you are automatically considered for every scholarship for which you qualify. Program for International Education and Social Change (PIESC) Scholarship. Support students from areas of crisis and conflict. Be age 25 or under at entry. Demonstrate extreme financial need.",
      "Bard College Berlin accepts applications for entry to our BA degree programs and one-year programs in Fall 2027. The Regular Decision application deadline is January 10, 2027, at 23:59 (11:59 PM) in your time zone.",
      "Regular Decision Application/Financial Aid Application due: January 10 Notification: Late March. We are now accepting applications for entry in Fall 2027."
    ), Seq((0, "PIESC", "Other"), (1, "Fall 2027", "Fall 2028"), (1, "23:59", "12:00"), (2, "January 10", "January 12")))
  }

  test("Bard's off-host robots redirect is limited to the reviewed 404 URL") {
    import java.net.URI
    import scholarshipmap.collectors.PublicClient.bardRobotsRedirect
    val policy = URI.create("https://berlin.bard.edu/robots.txt")
    val missing = URI.create("https://www.bard.edu/404/index.php")
    assert(bardRobotsRedirect(policy, missing))
    assert(!bardRobotsRedirect(policy.resolve("/admissions/"), missing))
    assert(!bardRobotsRedirect(URI.create("https://example.org/robots.txt"), missing))
    assert(!bardRobotsRedirect(policy, missing.resolve("/other")))
    assert(!bardRobotsRedirect(policy, URI.create("https://www.bard.edu.evil.example/404/index.php")))
  }

  test("Griffith renews only the Australian Year 12 exception and expires in Brisbane") {
    renew("scholarpal-9c0fe6812c823df1ad6d2e70", Seq(
      "Vice Chancellor's International Scholarship for undergraduate students at Griffith University. " +
      "Once you have your Letter of Offer, apply for the scholarship by the closing date for your commencing trimester. " +
      "If you don’t accept the scholarship by the date specified in your Scholarship Letter, the scholarship will be withdrawn. " +
      "When the limit for scholarship acceptances has been reached, the Griffith International Scholarship Office will advise applicants that all available scholarships have been awarded and the scholarships are withdrawn. " +
      "Students commencing Trimester 1 2027 Apply by: 28 November 2026 Receive outcome by: 11 December 2026 " +
      "Students completing Australian Year 12 only Apply by: 2 January 2027 " +
      "Students commencing Trimester 2 2027 Apply by: 10 April 2027"
    ), Seq((0, "Australian Year 12 only", "all schools"), (0, "2 January", "5 January"),
      (0, "10 April", "16 April"), (0, "Letter of Offer", "reference"),
      (0, "10 April 2027", "10 April 2027. The scholarship will be withdrawn.")))
  }

  test("UCD regional dates must agree with the separate offer prerequisite") {
    renew("finder-6266", Seq(
      "Applications for the 2027/28 Global Excellence Scholarships are Now Open. " +
      "Students must first have received an offer (or a conditional offer) to study on an eligible UCD course. " +
      "February 1, 2027: North America Undergraduate Applications " +
      "February 28, 2027: South Asia Graduate Taught Applications. Middle East, Africa and Pakistan Undergraduate and Graduate Taught Applications " +
      "March 31, 2027: All Other Regions Applications " +
      "Applicants without an offer must submit their programme application by February 5, 2027."
    ), Seq((0, "Now Open", "Opening Soon"), (0, "2027/28", "2028/29"), (0, "North America", "Europe"),
      (0, "February 28", "February 25"), (0, "March 31", "March 10"), (0, "February 5", "February 7")))
  }

  test("NUS requires open IB and international windows on the admissions calendar") {
    renew("scholars4dev-32383", Seq(
      "The ASEAN Undergraduate Scholarship is offered to support outstanding freshmen from ASEAN member countries (excluding Singapore). " +
      "Candidates will be considered and shortlisted for the scholarship through their application for undergraduate admission to NUS.",
      "Academic Year 2027 / 2028 NUS High School Diploma Application Period 16 December 2026 to 4 January 2027 [Closed] " +
      "Polytechnic Diploma from Singapore Application Period 16 December 2026 to 3 February 2027 [Open] " +
      "IB Diploma Application Period 16 December 2026 to 17 February 2027 [Open] " +
      "Singapore-Cambridge GCE A-Level Application Period 18 February 2027 (Late Afternoon) to 19 March 2027 [Closed] " +
      "Academic Year 2027 / 2028 International Qualifications (except IB Diploma) Application Period 16 December 2026 to 17 February 2027[Open]"
    ), Seq((0, "excluding Singapore", "including Singapore"), (1, "2027 / 2028", "2028 / 2029"),
      (1, "17 February 2027 [Open]", "17 February 2027 [Closed]"), (1, "2027[Open]", "2027[Closed]"),
      (1, "3 February", "8 February"), (1, "19 March", "25 March")))
  }
}
