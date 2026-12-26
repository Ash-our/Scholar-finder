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
}
