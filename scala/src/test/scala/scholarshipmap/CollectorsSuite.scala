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
  test("normalization preserves estimated, absent year, explicit GPA scales and postdoctoral distinctions") {
    assertEquals(Normalize.parseDeadline("Usually October (estimated)"), (None, "estimated"))
    assertEquals(Normalize.parseDeadline("July 31"), (None, "recurring"))
    assertEquals(Normalize.parseDeadline("30 February 2027"), (None, "unknown"))
    assertEquals(Normalize.parseDeadline("2026-12-01Tgarbage"), (None, "unknown"))
    assertEquals(Normalize.parseDeadline("November 30, 2026"), (Some("2026-11-30"), "confirmed"))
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
  test("Amideast requires current SGFP date proof and a closed statement clears stale open proof") {
    val html = "<main id='content'><h1 class='page-title'>Sousou Graduate Fellows Program SGFP</h1><div class='field--name-body'>Master's supplemental tuition gap for Fall 2027. Opens: November 1, 2026. Closes: January 31, 2027.</div></main>"
    val award = Adapters.parseAmideastDetail(html, Adapters.sgfp, now)
    assertEquals(award("countries"), Arr("GB", "US")); assertEquals(award("funding"), Str("partial")); assertEquals(award("reported_status"), Str("open")); assert(award("official_verified_at") != Null)
    val closed = Adapters.parseAmideastDetail(html.replace("Master's supplemental", "Applications are now closed. Master's supplemental"), Adapters.sgfp, now)
    assertEquals(closed("reported_status"), Str("closed")); assertEquals(closed("official_verified_at"), Null); assertEquals(closed("open_evidence"), Null)
  }
  test("Amideast discovers individual programmes and retains older closed calls without an invented opening") {
    val html = "<main id='content'><h1 class='page-title'>Fulbright Scholarship</h1><div class='field--name-body'>Graduate study in the United States. Applications closed on May 1, 2025.</div></main>"
    val pages = new Pages(Map(Adapters.sgfp -> html, Adapters.amideastBase + "/west-bank/find-a-scholarship/graduate-study" -> "<main id='content'><h2 class='sublanding-header2'><a href='/west-bank/fulbright'>Fulbright</a></h2></main>", Adapters.amideastBase + "/west-bank/find-a-scholarship/undergraduate-study" -> "", Adapters.amideastBase + "/west-bank/fulbright" -> html))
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
