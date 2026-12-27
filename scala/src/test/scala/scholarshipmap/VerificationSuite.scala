package scholarshipmap

import java.nio.file.Paths
import java.time.{Instant, OffsetDateTime}
import scholarshipmap.collectors.{Adapters, Json, PageClient, Verification}
import ujson.{Arr, Null, Obj, Str}

class VerificationSuite extends munit.FunSuite {
  private val now = Instant.parse("2026-11-26T12:00:00Z")
  private def award: Obj = Domain.scholarship(DomainTestData.award)
  private def rule: Obj = Obj("url" -> "https://example.org/award", "match" -> Obj("cycle" -> "2027", "deadline" -> "2026-12-14"), "patterns" -> Arr("Engineering Masters", "2027", "14 December 2026", "Applications are open"))
  private val html = "<main>Engineering Masters 2027. Applications are open. Deadline 14 December 2026.</main>"
  test("funding conditions and a separate admissions calendar must both match on every read") {
    val r = rule
    val calendar = "https://dates.example.org/admissions"
    val dates = "Regular application period 2027 ends 14 December 2026"
    r("supporting_pages") = Arr(Obj("url" -> calendar, "patterns" -> Arr("Regular application period 2027", "14 December 2026")))
    val known = Obj(award("id").str -> r)
    assert(Verification.hosts(known).contains("dates.example.org"))
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]
    def read(body: => String) = Verification.verifyOne(award, known, new PageClient {
      def get(url: String): String = if (url == calendar) body else html
    }, (url, _) => errors += url, now)
    val verified = read(dates)
    assertEquals(verified("official_verified_at"), Str(now.toString))
    for (body <- Seq(html, dates)) assert(verified("verification_note").str.contains(Json.sha256(body)))
    assertEquals(Verification.fromHtml(verified, r, html, now)("official_verified_at"), Null)
    assert(errors.isEmpty)
    for (wrong <- Seq(dates.replace("2027", "2028"), dates.replace("14", "15"),
        dates + " Applications are closed.", "<footer>" + dates + "</footer>")) {
      assertEquals(read(wrong)("official_verified_at"), Null)
    }
    assertEquals(read(throw new java.io.IOException("offline")), award)
    assertEquals(errors.toList, List.fill(5)(calendar))
  }

  test("verification requires matching source call identity and full official text") {
    val fresh = Json.copy(award); fresh("official_verified_at") = Null
    val verified = Verification.fromHtml(fresh, rule, html, now)
    assert(verified("official_verified_at") != Null); assertEquals(verified("reported_status"), Str("open")); assert(verified("verification_note").str.contains(Json.sha256(html)))
    assertEquals(Verification.fromHtml(fresh, rule, html.replace("2027", "2025"), now)("official_verified_at"), Null)
    val otherCycle = Json.copy(fresh); otherCycle("cycle") = "2028"
    assertEquals(Verification.fromHtml(otherCycle, rule, html, now), otherCycle)
    val fakeHeader = "<header>" + html + "</header><main>Different call</main>"
    assertEquals(Verification.fromHtml(fresh, rule, fakeHeader, now)("official_verified_at"), Null)
  }
  test("current closure and expired review clear prior open proof") {
    val simple = Obj("url" -> "https://example.org/award", "match" -> Obj("cycle" -> "2027"), "patterns" -> Arr("2027"))
    val closed = Verification.fromHtml(award, simple, "<main>2027. Applications are now closed.</main>", now)
    assertEquals(closed("official_verified_at"), Null); assertEquals(closed("reported_status"), Str("unknown")); assertEquals(closed("open_evidence"), Null)
    simple("review_until") = "2026-11-25T00:00:00Z"
    assertEquals(Verification.fromHtml(award, simple, html, now)("official_verified_at"), Null)
  }
  test("undergraduate guidance keeps holds separate from dated official reviews and protects newer evidence") {
    val root = Paths.get("")
    val cases = ujson.read(java.nio.file.Files.readString(root.resolve("data/curation.json"))).obj
      .filter { case (_, rule) => Json.str(rule, "verification_note").startsWith("مراجعة ") }
    assertEquals(cases.size, 13)
    val dated = Map(
      "scholars4dev-32383" -> ("2027-02-17", "17 شباط"),
      "finder-6266" -> ("2027-02-01", "28 شباط للشرق الأوسط"),
      "scholarpal-9c0fe6812c823df1ad6d2e70" -> ("2027-01-02", "الأسترالي فقط"),
      "finder-6443" -> ("2027-01-10", "23:59 بتوقيتك المحلي")
    )
    for ((id, rule) <- cases) {
      val original = Obj.from(rule("_match").obj)
      original("verification_note") = ""
      val row = Domain.scholarship(Json.merge(original, Obj("id" -> id, "source_id" -> id.takeWhile(_ != '-'),
        "source_record_id" -> id, "source_url" -> "https://example.org/listing", "fetched_at" -> reviewTime.toString)))
      val noted = Enrichment.curate(row, root)
      assertEquals(noted("verification_note"), rule("verification_note"), id)
      if (id == "finder-6230" || id == "finder-6159") {
        val guidance = noted("deadline_text").str
        assert(guidance.contains("CSS") && guidance.contains("15 كانون الثاني"), id)
        assert(guidance.contains("22 تشرين الثاني 2026") && guidance.contains("نموذج جديد"), id)
        val previous = Json.merge(row, Obj("verification_note" -> rule("_match")("verification_note")(1)))
        assertEquals(Enrichment.curate(previous, root), noted, id)
        assertEquals(noted("opens_at"), Null, id)
        if (id == "finder-6230") {
          assert(guidance.contains("22 كانون الثاني") && guidance.contains("1 شباط"))
        } else assert(guidance.contains("أولوية"))
      }
      if (dated.contains(id)) {
        val checked = Instant.parse(noted("official_verified_at").str)
        assertEquals(checked.toString.take(10), "2026-12-27", id)
        assertEquals(Catalog.applicationState(noted, checked), "open", id)
        assertEquals(Enrichment.curate(noted, root), noted, id)
        val (date, scope) = dated(id)
        assertEquals(noted("deadline").str, date, id)
        assert(noted("deadline_text").str.contains(scope), id)
        assert(noted("deadline_text").str.contains("\n"), id)
        val previous = Json.merge(row, Obj("verification_note" -> rule("_match")("verification_note")(1)))
        assertEquals(Enrichment.curate(previous, root), noted, id)
        assertNotEquals(Catalog.applicationState(noted, checked.plusSeconds(7 * 86400 + 1)), "open", id)
      } else {
        if (Set("scholarpal-969ccecde471a46de4db976d", "finder-6074", "finder-1043")(id)) {
          assertEquals(noted("deadline_confidence"), Str("unknown"), id)
          assertEquals(noted("open_evidence"), Null, id)
          assert(noted("deadline_text").str.contains("\n"), id)
        }
        if (id == "finder-6381" || id == "finder-4466") {
          assertEquals(noted("opens_at"), Null, id)
          assert(noted("deadline_text").str.startsWith("القبول"), id)
          assertEquals(Catalog.applicationState(noted, Instant.parse("2027-01-10T12:00:00Z")), "unverified", id)
        }
        assertEquals(noted("deadline"), row("deadline"), id)
        assertEquals(noted("official_verified_at"), Null, id)
        assertEquals(Catalog.applicationState(noted, reviewTime), "unverified", id)
      }
      for (change <- Seq(Obj("deadline" -> "2028-01-01"), Obj("official_verified_at" -> reviewTime.toString),
          Obj("verification_note" -> "Newer review"), Obj("reported_status" -> "closed"))) {
        val changed = Json.merge(row, change)
        assertEquals(Enrichment.curate(changed, root), changed, id)
      }
    }
  }

  test("curation is scoped to reviewed title, cycle and source deadline") {
    val root = Paths.get("").toAbsolutePath
    val fresh = Json.copy(award); fresh("id") = "finder-5138"; fresh("source_id") = "finder"; fresh("source_record_id") = "5138"
    fresh("title") = "University of Luxembourg YADIAS Doctoral Fellowships 2027 (Young Academics Doctoral fellows IAS)"
    fresh("cycle") = "2027 application cycle"; fresh("deadline") = "2027-11-30"
    assertEquals(Enrichment.curate(fresh, root), fresh)
    fresh("cycle") = "2026 application cycle"; fresh("deadline") = "2026-12-15"; assertEquals(Enrichment.curate(fresh, root), fresh)
    fresh("deadline") = "2026-11-30"; assertEquals(Enrichment.curate(fresh, root)("deadline"), Str("2026-11-30T14:00:00+01:00"))
  }
  test("all four reviewed official seeds require successful live HTML reads") {
    val root = Paths.get("").toAbsolutePath; val seeds = Adapters.programmes(root)
    assertEquals(seeds.size, 4)
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]
    val unreachable = new scholarshipmap.collectors.PageClient { def get(url: String): String = throw new java.io.IOException("network unavailable") }
    assertEquals(Adapters.collect("official", root, unreachable, 4, now, (url, _) => errors += url).size, 0)
    assertEquals(errors.size, 4)
  }
  test("official adapter verifies each reviewed seed only after successful matching read") {
    val root = java.nio.file.Files.createTempDirectory("scala-official-fixtures-"); java.nio.file.Files.createDirectories(root.resolve("data"))
    val seed = Json.copy(award); seed("id") = "official-test-2027"; seed("source_record_id") = "test-2027"; seed("official_verified_at") = Null
    java.nio.file.Files.writeString(root.resolve("data/official-programmes.json"), ujson.write(Arr(seed)))
    java.nio.file.Files.writeString(root.resolve("data/verification-rules.json"), ujson.write(Obj("official-test-2027" -> rule)))
    val pages = new scholarshipmap.collectors.PageClient { def get(url: String): String = html }
    val records = Adapters.collect("official", root, pages, 1, now, (url, error) => throw new AssertionError(url, error))
    assertEquals(records.size, 1); assert(records.head("official_verified_at") != Null); assertEquals(records.head("open_evidence"), Str("accepting_applications"))
    val broken = Json.copy(rule); broken("patterns") = Arr()
    assertEquals(Verification.fromHtml(seed, broken, html, now)("official_verified_at"), Null)
  }

  private val reviewTime = Instant.parse("2026-12-10T12:00:00Z")
  private val known = Verification.rules(Paths.get(""))
  test("Westminster's January notice confirms closure only for the reviewed award and intake") {
    val root = Paths.get("")
    val seed = Adapters.programmes(root).find(_("id").str == "official-westminster-jan2027").get
    val rule = known("official-westminster-jan2027")
    val notice = """<main><h1>International Postgraduate Excellence Award – January 2027</h1>
      <p>Applications are currently closed.</p></main>"""
    val reviewedAt = Instant.parse("2026-12-26T12:00:00Z")
    val record = Verification.fromHtml(Domain.scholarship(seed), rule, notice, reviewedAt)
    assertEquals(record("reported_status"), Str("closed"))
    assertEquals(record("official_verified_at"), Null)
    assertEquals(record("open_evidence"), Null)
    for (wrong <- Seq(notice.replace("2027", "2028"), notice.replace("Excellence Award", "Bursary"),
      notice.replace("currently closed", "under review"), "<footer>" + notice + "</footer>")) {
      assertEquals(Verification.fromHtml(Domain.scholarship(seed), rule, wrong, reviewedAt)("reported_status"), Str("unknown"))
    }
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]
    val pages = new PageClient { def get(url: String): String = if (url == rule("url").str) notice else "<main>Unrelated</main>" }
    val records = Adapters.collect("official", root, pages, 4, reviewedAt, (url, _) => errors += url)
    assertEquals(records.count(_("reported_status") == Str("closed")), 1)
    assertEquals(errors.size, 3)
    assert(!errors.contains(rule("url").str))
  }

  private def listing(id: String, title: String): Obj = Domain.scholarship(Obj(
    "id" -> id, "source_id" -> "finder", "source_record_id" -> id, "title" -> title,
    "source_url" -> ("https://example.org/" + id), "fetched_at" -> reviewTime.toString))
  private def read(record: Obj, url: String, page: String, rules: Obj = known, at: Instant = reviewTime): Obj = {
    val client = new PageClient { def get(target: String): String = { assertEquals(target, url); page } }
    Verification.verifyOne(record, rules, client, (_, _) => (), at)
  }

  private val mopgaTitle = "French Government MOPGA 2027 Visiting Fellowship for Early Career Researchers (Make Our Planet Great Again)"
  private val form = "https://campusfrance.smapply.io/prog/mopga_2027/"
  private def mopga = Json.merge(listing("finder-5208", mopgaTitle), Obj("official_url" -> "https://www.campusfrance.org/en/mopga-2027",
    "cycle" -> "2026 application cycle", "deadline" -> "2026-12-15", "deadline_confidence" -> "confirmed"))
  private val dates = """<div class="sma-profile-profile-card-dates"><div>Opens<h5 class="sma-automation-open-date">15 Sep 2026 06:00 (CEST)</h5></div>
    <div>Deadline<h5 class="sma-automation-deadline">15 Dec 2026 23:59 (CET)</h5></div></div>"""
  private val portalHtml = "<h2>MOPGA 2027: Visiting Fellowship Program for Early Career Researchers</h2>" + dates

  test("an unlisted grant verifies directly against its award portal and keeps the provider's exact cutoffs") {
    val verified = read(mopga, form, portalHtml)
    assertEquals(Catalog.applicationState(verified, reviewTime), "open")
    assertEquals(verified("source_url"), mopga("source_url"))
    assertEquals(verified("official_url"), Str(form))
    assertEquals(OffsetDateTime.parse(verified("deadline").str).toInstant, Instant.parse("2026-12-15T22:59:00Z"))
    assertEquals(Catalog.applicationState(verified, Instant.parse("2026-12-15T22:59:01Z")), "closed")
    val before = Instant.parse("2026-09-15T03:59:59Z")
    val early = read(mopga, form, portalHtml, at = before)
    assertEquals(Catalog.applicationState(early, before), "upcoming")
    assertEquals(Catalog.applicationState(early, before.plusSeconds(1)), "open")
    assertEquals(read(verified, form, portalHtml), verified)
  }

  test("portal proof requires the same award, year and one consistent official funding window") {
    val wrongDeadline = Json.merge(mopga, Obj("deadline" -> "2026-12-16"))
    assertEquals(read(wrongDeadline, form, portalHtml)("official_verified_at"), Null)
    for (page <- Seq(portalHtml.replace("MOPGA 2027", "MOPGA 2025"), portalHtml.replace("MOPGA", "Different"),
      portalHtml.replace("Visiting Fellowship", "Degree Admission"), portalHtml.replace("(CET)", "(CEST)"),
      portalHtml + dates.replace("23:59", "12:00"), portalHtml + "<p>Admissions open. No scholarships are available.</p>")) {
      assertEquals(Catalog.applicationState(read(mopga, form, page), reviewTime), "unverified")
    }
    val oldCycle = Json.merge(mopga, Obj("cycle" -> "2025 application cycle"))
    assertEquals(read(oldCycle, form, portalHtml)("official_verified_at"), Null)
    val differentHost = Json.merge(mopga, Obj("official_url" -> "https://elsewhere.example/prog/mopga_2027/"))
    val noRead = new PageClient { def get(target: String): String = fail("Unexpected request to " + target) }
    assertEquals(Verification.verifyOne(differentHost, known, noRead, (_, _) => (), reviewTime), differentHost)
  }

  test("Finder and ScholarPal listings for the same GLOBE intake use one reviewed official call") {
    val call = known("globe-call-2027")
    val first = Json.merge(listing("finder-5895", call("listings")(0)("title").str),
      Obj("cycle" -> "2027 application cycle", "deadline" -> "2027-01-04"))
    val second = Json.merge(listing("scholarpal-copy", call("listings")(1)("title").str), Obj("source_id" -> "scholarpal"))
    val page = "<main>GLOBE Master programme. 3rd Edition (2027-2029) is Now OPEN! 28th September 2026 until 4th January 2027. (EMJM) scholarships are available.</main>"
    val url = call("url").str
    for (original <- Seq(first, second)) {
      val verified = read(original, url, page)
      assertEquals(Catalog.applicationState(verified, reviewTime), "open")
      assertEquals(verified("deadline"), Str("2027-01-04"))
      assertEquals(verified("id"), original("id"))
      assertEquals(read(verified, url, page), verified)
      assertEquals(read(verified, url, page.replace("scholarships are available", "admissions are open"))("official_verified_at"), Null)
      assertEquals(read(verified, url, page + " Erasmus Mundus Scholarships (EMS) will not be offered.")("official_verified_at"), Null)
    }
    val stale = Json.merge(first, Obj("cycle" -> "2026 application cycle"))
    val noRead = new PageClient { def get(target: String): String = fail("Unexpected request to " + target) }
    assertEquals(Verification.verifyOne(stale, known, noRead, (_, _) => (), reviewTime), stale)
    val ambiguous = Obj("first" -> call, "second" -> call)
    assertEquals(Verification.verifyOne(first, ambiguous, noRead, (_, _) => (), reviewTime), first)
    val query = Verification.candidateQuery(known)("$or").arr
    assert(query.exists(_.obj.get("title").exists(_("$in").arr.contains(second("title")))))
    assert(query.exists(_.obj.get("official_url").exists(v => mopga("official_url").str.matches(v("$regex").str))))
  }
}
