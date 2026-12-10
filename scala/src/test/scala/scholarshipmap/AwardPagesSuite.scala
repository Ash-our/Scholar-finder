package scholarshipmap

import java.nio.file.Paths
import java.time.Instant
import munit.FunSuite
import scholarshipmap.collectors.{Adapters, AwardPages, PageClient}
import ujson.{Arr, Null, Str}

class AwardPagesSuite extends FunSuite {
  private val observed = Instant.parse("2026-12-10T12:00:00Z")
  private val euroculture = """<h1>Euroculture</h1><p>€1,400 per month for living expenses.</p><p>Full tuition fee waiver.</p>
    <p>Scholarships are available for the 2027–2029 intake.</p>
    <ul><li>Applications open – 15 October 2026</li>
    <li>Erasmus Mundus scholarship application deadline – 15 January 2027</li>
    <li>Deadline for self-funded students – 1 June 2027</li></ul>"""
  private val ucl = """<h1>UCL Global Master’s Scholarship</h1><p>Value: £14,000</p>
    <p>Deadline: 5pm BST, Thursday 6 May 2027</p><p>Offer of admission by 17 May 2027.</p>"""

  private def parse(id: String, page: String) = AwardPages.parse(AwardPages.byId(id), page, observed)

  test("Erasmus reads the funded window and detects a change or an explicit closure") {
    val before = parse("euroculture", euroculture)
    assertEquals(before("deadline"), Str("2027-01-15"))
    assertEquals(before("reported_status"), Str("open"))
    val after = parse("euroculture", euroculture.replace("15 January", "22 January"))
    assertEquals(after("id"), before("id"))
    assertEquals(after("deadline"), Str("2027-01-22"))
    val closed = parse("euroculture", euroculture + "<p>Applications are closed.</p>")
    assertEquals(closed("reported_status"), Str("closed"))
    assertEquals(closed("official_verified_at"), Null)
  }

  test("course deadlines and recurring windows do not acquire a year") {
    val cambridge = parse("cambridge-trust", """<h1>Bseisu-University of Cambridge Scholarship</h1>
      <p>Eligible citizens of Jordan and Palestine.</p><li>University tuition fee</li><li>Annual maintenance</li>
      <p>Check the funding deadline specific to your course.</p>""")
    assertEquals(cambridge("nationalities"), Arr("JO", "PS"))
    assertEquals(cambridge("deadline"), Null)
    assert(cambridge("deadline_text").str.contains("your course"))
    val hohenheim = parse("hohenheim", """<h1>Agricultural Economics</h1><p>Tuition fees waived, with a living stipend.</p>
      <p>Scholarship application period: November 15 – December 15</p>""")
    assertEquals(hohenheim("deadline"), Null)
    assertEquals(hohenheim("deadline_confidence"), Str("recurring"))
  }

  test("UK clocks follow the published time and a deadline alone does not establish opening") {
    val record = parse("ucl", ucl)
    assertEquals(java.time.OffsetDateTime.parse(record("deadline").str).toInstant, Instant.parse("2027-05-06T16:00:00Z"))
    assertEquals(record("deadline_timezone"), Str("Europe/London"))
    assertEquals(record("reported_status"), Str("unknown"))
    assertEquals(record("official_verified_at"), Null)
    assertEquals(parse("ucl", ucl + "<p>Deadline: 4pm BST, Friday 7 May 2027</p>")("deadline"), Null)
    val goldsmiths = parse("goldsmiths", """<h1>Palestinian Scholarship</h1><li>Be Palestinian</li>
      <p>Full tuition fee waiver and a living allowance.</p><p>Applications for 2027 entry will open on 29 January 2027.</p>
      <p>The deadline for submitting a scholarship application will be 31 March 2027.</p>""")
    assertEquals(goldsmiths("reported_status"), Str("upcoming"))
    assertEquals(goldsmiths("nationalities"), Arr("PS"))
  }

  test("scheduled adapters fetch the registered URL and reject missing award evidence") {
    val root = Paths.get(".")
    AwardPages.pages.foreach { page =>
      var requests = Vector.empty[String]
      val client = new PageClient {
        def get(url: String): String = { requests :+= url; "<title>Search</title><p>Browse scholarships</p>" }
      }
      var errors = Vector.empty[String]
      val records = Adapters.collect(page.id, root, client, 20, observed, (url, _) => errors :+= url)
      assertEquals(requests, Vector(page.url))
      assertEquals(errors, Vector(page.url))
      assert(records.isEmpty)
    }
    intercept[IllegalArgumentException](parse("ucl", "<h1>UCL Global Master's Scholarship</h1><p>Page moved</p>"))
  }
}
