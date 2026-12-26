package scholarshipmap

import java.nio.file.Paths
import java.time.Instant
import scholarshipmap.collectors.{Json, PageClient, Verification}
import ujson.{Null, Obj, Str}

/** These are abbreviated evidence fixtures. A live page read is required in production. */
class ReviewedCallsSuite extends munit.FunSuite {
  private val rules = Verification.rules(Paths.get(""))
  private val now = Instant.parse("2026-12-26T12:00:00Z")

  private def checkCall(id: String, evidence: String, date: String, expected: String): Unit = {
    val rule = rules(id)
    val selector = rule("match")
    val cycle = selector("cycle").arrOpt.map(_.head).getOrElse(selector("cycle"))
    val source = id.takeWhile(_ != '-')
    val record = Domain.scholarship(Obj("id" -> id, "source_id" -> source, "source_record_id" -> id,
      "title" -> selector("title"), "source_url" -> ("https://example.org/" + id), "cycle" -> cycle,
      "deadline" -> date, "fetched_at" -> now.toString))
    val page = new PageClient { def get(url: String): String = {
      assertEquals(url, rule("url").str)
      "<main>" + evidence + "</main>"
    }}
    def verify(row: Obj) = Verification.verifyOne(row, rules, page, (_, error) => throw error, now)
    val result = verify(record)
    assertEquals(result("deadline").str, expected, id)
    assertEquals(Catalog.applicationState(result, now), "open", id)
    assertEquals(result("official_verified_at"), Str(now.toString))
    assertEquals(verify(result), result, id)
    val cutoff = Catalog.deadlineSortKey(result)
    assertEquals(Catalog.applicationState(result, cutoff.plusSeconds(1)), "closed", id)
    for (changed <- Seq(evidence.replace("2027", "2028"), evidence + " Applications are closed.", "<footer>" + evidence + "</footer>")) {
      assertEquals(Verification.fromHtml(result, rule, changed, now)("official_verified_at"), Null, id)
    }
    val other = Json.merge(record, Obj("deadline" -> "2028-01-01"))
    assertEquals(verify(other), other, id)
  }

  test("Palestine scholarships check the intake, prerequisites and local cutoffs") {
    checkCall("finder-654", "St Andrews Education for Palestinian Students (STEPS) Application period opens Friday 13 November 2026 Application period closes Thursday 8 April 2027 Entry 2027",
      "2027-04-08", "2027-04-08")
    checkCall("finder-6390", "Tibawi Trust Award. Palestinian origin fully enrolled in the 2026/27 academic year. Complete the online application form by 11:59am UK local time on 8 January 2027",
      "2027-01-08", "2027-01-08T11:59:00Z")
    checkCall("finder-6073", "Bseisu-WMG scholarships for 2027 entry. Applications Open: Deadline Monday 17th May 2027. Course applications must be submitted before 30th April 2027. Apply Now",
      "2027-04-30", "2027-04-29")
  }
}
