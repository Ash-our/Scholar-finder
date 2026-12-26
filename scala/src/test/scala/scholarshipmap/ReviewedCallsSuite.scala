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

  test("master's calls use scholarship rounds and preserve exact local times") {
    checkCall("finder-6207", "Excellence in Analytical Chemistry. Admission for admission period 1 is now open. Admission period 1 Open: Nov 5, 2026 – Jan 5, 2027. Applying for Erasmus Mundus scholarship",
      "2027-01-05", "2027-01-05")
    checkCall("finder-5892", "GLOCAL. 2027-2029 Erasmus Mundus Scholarship and Self-funded applications are now open. Scholarship applications (all tracks): 14th January 2027, 1300 (UK time)",
      "2027-01-14", "2027-01-14T13:00:00Z")
    checkCall("finder-6264", "RESCO. 2027–2029 intake opened on 16 November 2026. Erasmus Mundus Scholarship Applicants Deadline: 28 February 2027. Application open",
      "2027-02-28", "2027-02-28")
    checkCall("finder-4981", "MULTICOM. Application period: 1 November 2026 - 12 February 2027. Applications are currently open. Automatically considered for a scholarship. Full Erasmus Mundus scholarship",
      "2027-02-12", "2027-02-12")
    checkCall("finder-6133", "Erasmus Mundus Human Response. Scholarship Applications for the 2027/2029 edition OPEN. Scholarship round of Applications end 7 January 2027. APPLY HERE",
      "2027-01-07", "2027-01-07")
    checkCall("finder-6134", "Journalism, Media and Globalisation welcomes applications. 2027–2029 programme. Application period: 1 November – 10 January (13:00 Central European Time). Apply for both admission and the Erasmus Mundus scholarship",
      "2027-01-10", "2027-01-10T13:00:00+01:00")
    checkCall("finder-6054", "Inspiring the Outstanding Scholarship. Academic year 2027-2028. Applications open 15 October 2026. Application deadline 15 January 2027, 23.59 CET",
      "2027-01-15", "2027-01-15T23:59:00+01:00")
  }

  test("doctoral deadlines distinguish application, nomination and funding rounds") {
    val year = "Academic year 2027/2028. "
    checkCall("finder-6375", year + "Janet Watson PhD Scholarship in Earth Science and Engineering. Application deadline 11/01/2027. If the supervisor agrees, submit your PhD application via the Imperial application portal by 11 January 2027",
      "2027-01-11", "2027-01-11")
    checkCall("finder-6376", year + "Design Engineering PhD Scholarship (DEPS). Application deadline 11/01/2027. Submit your PhD application through the Imperial College application portal. Automatically consider eligible applicants",
      "2027-01-11", "2027-01-11")
    checkCall("finder-6377", year + "Alex Fortescue PhD Scholarship. Human and Artificial Intelligence. Application deadline 01/03/2027. Submit PhD application to Electrical and Electronic Engineering department by 1st March 2027",
      "2027-03-01", "2027-03-01")
    checkCall("finder-6378", year + "Maria Petrou PhD Scholarship for Women. Nominated for the scholarship by their prospective supervisor. Submit your PhD application to the Department of Electrical and Electronic Engineering by Monday 1 March 2027",
      "2027-03-01", "2027-03-01")
    checkCall("finder-6374", year + "Hans Rausing Scholarship. Application deadline 10/02/2027. Receive an offer of a place for the autumn 2027 entry term. Complete our Scholarship application form by the deadline of 23:59 (UK local time) on 10 February 2027",
      "2027-02-10", "2027-02-10T23:59:00Z")
    checkCall("scholarpal-abdf12c92966843ac87646a0", "President's PhD scholarships. 2027–28 academic year. Submit your application for admission to study at Imperial. Applicants who apply by 23:59 (UK time) 11 January 2027",
      "2027-01-11", "2027-01-11T23:59:00Z")
    checkCall("scholarpal-3f393ad2bc40ae6dad2263af", "ANSO-CAS-TWAS/UNESCO PhD Scholarship. Opening date of call: 17 November 2026. Closing date of call: 28 February 2027. Deadline for Applicants and Referees: 28 February 2027 (Beijing Time)",
      "2027-02-28", "2027-02-28")
  }
}
