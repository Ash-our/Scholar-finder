package scholarshipmap

import java.nio.file.Paths
import java.time.Instant
import scholarshipmap.collectors.{Json, PageClient, Verification}
import ujson.{Null, Obj, Str}

/** These are abbreviated evidence fixtures. A live page read is required in production. */
class ReviewedCallsSuite extends munit.FunSuite {
  private val rules = Verification.rules(Paths.get(""))
  private val now = Instant.parse("2026-12-26T12:00:00Z")

  private def checkCall(id: String, evidence: String, date: String, expected: String,
      supporting: Seq[String] = Seq.empty): Unit = {
    val rule = rules(id)
    val selector = rule("match")
    val cycle = selector("cycle").arrOpt.map(_.head).getOrElse(selector("cycle"))
    val source = id.takeWhile(_ != '-')
    val record = Domain.scholarship(Obj("id" -> id, "source_id" -> source, "source_record_id" -> id,
      "title" -> selector("title"), "source_url" -> ("https://example.org/" + id), "cycle" -> cycle,
      "deadline" -> date, "fetched_at" -> now.toString))
    val urls = rule("url").str +: Json.arr(rule, "supporting_pages").map(_("url").str)
    assertEquals(urls.size, supporting.size + 1, id)
    val pages = urls.zip(evidence +: supporting).toMap
    val page = new PageClient { def get(url: String): String = "<main>" + pages(url) + "</main>" }
    def verify(row: Obj) = Verification.verifyOne(row, rules, page, (_, error) => throw error, now)
    val result = verify(record)
    // MongoDB preserves distinct source cycles as separate catalogue rows.
    assertEquals(result("cycle"), record("cycle"), id)
    assertEquals(result("deadline").str, expected, id)
    assertEquals(Catalog.applicationState(result, now), "open", id)
    assertEquals(result("official_verified_at"), Str(now.toString))
    assertEquals(verify(result), result, id)
    val conditions = Json.arr(rule, "award_conditions").map(_.str).mkString(" ")
    if (conditions.nonEmpty) {
      val pageWithTerms = evidence + " " + conditions
      assertEquals(Verification.fromHtml(result, rule, pageWithTerms, now)("official_verified_at"), Str(now.toString), id)
      for (closure <- Seq("The scholarship will be withdrawn.", "Scholarship suspended.", "Applications are closed.")) {
        assertEquals(Verification.fromHtml(result, rule, pageWithTerms + " " + closure, now)("official_verified_at"), Null, id)
      }
    }
    val cutoff = Catalog.deadlineSortKey(result)
    assertEquals(Catalog.applicationState(result, cutoff.plusSeconds(1)), "closed", id)
    for (changed <- Seq(evidence.replace("2027", "2028").replace("2026", "2025"), evidence + " Applications are closed.", "<footer>" + evidence + "</footer>")) {
      if (changed != evidence) {
        assertEquals(Verification.fromHtml(result, rule, changed, now, pages.get)("official_verified_at"), Null, id)
      }
    }
    for (url <- urls.tail) {
      val other = pages.updated(url, "Applications are closed. " + pages(url))
      assertEquals(Verification.fromHtml(result, rule, evidence, now, other.get)("official_verified_at"), Null, id)
      val next = pages.updated(url, pages(url).replace("2027", "2028"))
      if (next != pages) assertEquals(Verification.fromHtml(result, rule, evidence, now, next.get)("official_verified_at"), Null, id)
    }
    val other = Json.merge(record, Obj("deadline" -> "2028-01-01"))
    assertEquals(verify(other), other, id)
  }

  test("Palestinian university grants require both online and physical submission") {
    checkCall("finder-6425", "بدء استقبال طلبات منحة الوزارة من الجامعات الفلسطينية للعام 2026. أن لا يقل معدل الثانوية العامة عن (90%) لخريجي الثانوية العامة الفلسطينية للعام 2026 فقط. الطلبة المقيمين في غزة جامعة القدس المفتوحة فقط تحميل جميع الوثائق المطلوبة الى حين عودة الدوام. من 17/12/2026 وحتى يوم الثلاثاء الموافق 29/12/2026. أي طالب يتقدم إلكترونياً فقط دون أن يسلم الوثائق ورقياً لن يدخل ضمن المنافسة",
      "2026-12-29", "2026-12-29")
  }

  test("Barenboim-Said distinguishes the recommended submission date from the final deadline") {
    checkCall("finder-6167", "Bachelor of Music, Master of Music, Preparatory, and Artist Diploma programs for the 2027-28 academic year opens on 2 November 2026 and will close on 8 January 2027. Applications submitted after this date will still be accepted until the final January deadline.",
      "2027-01-08", "2027-01-08", Seq(
        "No tuition or course fees. Bachelor of Music and Preparatory Program at the Akademie receive a means-independent, non-repayable monthly grant."))
  }

  test("KAIST checks the regular autumn round and the scholarship election together") {
    checkCall("finder-6451", "KAIST Scholarship. Applicants of International Student Admission. Application Period Same as Admission Application. Just check “KAIST scholarship” on the Statement of Financial Resources.",
      "2027-01-14", "2027-01-14T18:00:00+09:00", Seq(
        "Application Timeline for 2027 Admissions. Regular Admissions Spring Track Fall Track Fall Track Only Application Period & Document Submission November 10, 2026 ~ January 14, 2027, 6:00 PM (KST) Recommendation Letter Submission January 21, 2027, 6:00 PM (KST)"))
  }

  test("Gateway College requires the scholarship choice during the October intake application") {
    checkCall("finder-6047", "Tohoku University International Excellence Scholarship, beginning with students enrolling in the 2027 academic year. Undergraduate Level (Gateway College): Select \"Wish to apply for the scholarship\" when submitting your undergraduate admissions application. No separate application procedure is required.",
      "2027-01-14", "2027-01-14T12:00:00+09:00", Seq(
        "Gateway College. December 15-January 14 APPLY. October 2027 ENROLLMENT.",
        "Applications for admission to the Gateway College are now open. The deadline is January 14 (Thursday) at noon (JST)."))
  }

  test("AUBG uses current fall funding and the priority admission date") {
    checkCall("finder-6211", "AUBG Distinguished Scholarship. Every applicant is automatically reviewed for these scholarships. AUBG will award nine full-tuition scholarships to outstanding students for Fall 2027.",
      "2027-01-15", "2027-01-15", Seq(
        "Fall 2027 Applications Are Now Open. Submit your application for Fall 2027 Apply by Jan. 15"))
  }

  test("Axel Adler needs a first choice by January and supporting documents by February") {
    checkCall("finder-5863", "Axel Adler Scholarship 2027. International bachelor’s or master’s program. Required to pay tuition fees in Sweden. International campus-based program at the University of Gothenburg, as your first choice. Submit your application for studies by 15 January 2027. Pay the application fee and submit documents by 1 February 2027. Email with instructions around February 10, 2027.",
      "2027-01-15", "2027-01-15")
  }

  test("Umeå requires ranking a programme before registering scholarship interest") {
    checkCall("finder-4663", "Umeå University Scholarship for International Students. English at Umeå University* (Bachelor’s or Master’s). Timeline for 2027 15 January: Deadline to have a Umeå University programme as priority 1. 1 February: Deadline to pay application fee. 2–5 February: A personal invitation. 5 March (23:59 CET): Deadline to register interest for a scholarship.",
      "2027-01-15", "2027-01-15", Seq(
        "Main application round: Autumn 2027 entry First application round opens: 16 October 2026 Application deadline: 15 January 2027"))
  }

  test("Anders Wall is upcoming until the scholarship window opens in Sweden") {
    val id = "scholarpal-5731da6c4d3298a7dd4a0bbe"
    val rule = rules(id)
    val row = Domain.scholarship(Obj("id" -> id, "source_id" -> "scholarpal", "source_record_id" -> id,
      "source_url" -> "https://example.org/uppsala", "title" -> rule("match")("title"),
      "deadline" -> "2027-02-01", "cycle" -> Null, "fetched_at" -> now.toString))
    val evidence = "Uppsala University Bachelor's scholarships. The scholarship application period for students starting a programme in autumn 2027 is 16 January to 1 February 2027. Anders Wall's Scholarship for Studies at Uppsala University Open to Citizens of all countries in Africa. Anders Wall Scholarship for a degree programme at Uppsala University chosen as first priority."
    val dates = "The first admissions round is specifically for international students. 16 October 2026 Application round opens 15 January 2027 Application deadline + last day to rank your courses"
    val opening = Instant.parse("2027-01-15T23:00:00Z")
    val early = Verification.fromHtml(row, rule, evidence, now, _ => Some(dates))
    assertEquals(Catalog.applicationState(early, now), "upcoming")
    assertEquals(Catalog.applicationState(early, opening), "unverified")
    val fresh = Verification.fromHtml(early, rule, evidence, opening.minusSeconds(1), _ => Some(dates))
    assertEquals(Catalog.applicationState(fresh, opening.minusSeconds(1)), "upcoming")
    assertEquals(Catalog.applicationState(fresh, opening), "open")
    assertEquals(Catalog.applicationState(fresh, Instant.parse("2027-02-01T23:00:00Z")), "closed")
    assertEquals(Verification.fromHtml(fresh, rule, evidence.replace("Africa", "Asia"), opening, _ => Some(dates))("official_verified_at"), Null)
  }

  test("Richmond requires regular admission before the need-based aid deadline") {
    checkCall("scholarpal-4f7b0cbada7b35034eda03d5", "International Students and Non-U.S. Citizens. Need-based financial aid for the 2027-28 academic year. University of Richmond Certification of Financial Responsibility. 2027-28 CSS Profile application. Early Decision II February 1 Regular Decision February 1.",
      "2027-02-01", "2027-01-01", Seq(
        "Regular Decision - Undergraduate Admission - University of Richmond. January 1 Admission application due. February 1 Need-based financial aid application due.",
        "College Board expects CSS Profile services to resume by January 15, 2027. The service disruption will not affect your eligibility for financial aid at Richmond."))
  }

  test("Wells Mountain checks the 2027 application portal and closes at New York time") {
    checkCall("scholars4dev-5802", "2027 Wells Mountain Initiative Scholars Program. 35 years of age or younger as of August 1, 2027. First undergraduate degree. WMI Scholarship is a partial scholarship. Submit via the application portal by March 1, 2027 at 11:59 PM EST (New York). Log In to Apply.",
      "2027-03-01", "2027-03-01T23:59:00-05:00")
  }

  test("Nanyang deadlines are tied to the NUS High School and IB qualification windows") {
    checkCall("finder-6455", "Nanyang Global Scholarship. Full-time undergraduate degree programme. Submit their application for admission before submitting their application for scholarship. The scholarship application period is the same as the admission application period.",
      "2027-01-20", "2027-01-20", Seq("International Baccalaureate Admissions 15 October 2026 - 19 March 2027 Application for Scholarships Online application by 19 March 2027 Submission of photograph and appraisal form by 26 March 2027. NUS High School Diploma Admissions 1 December 2026 - 20 January 2027 Application for Scholarships Online application by 20 January 2027 Submission of photograph and appraisal form by 27 January 2027."))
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

  test("sanctuary calls distinguish local midday, evening and date-only cutoffs") {
    checkCall("finder-6342", "Asylum Seekers Scholarship. Applications for September 2027 are now open. Offer through UCAS from the University of Liverpool. Closing date 12pm on 9 April 2027",
      "2027-04-09", "2027-04-09T12:00:00+01:00")
    checkCall("finder-6347", "Royal Holloway Sanctuary Scholarship 2027. Seeking asylum in the UK. Apply now The deadline to apply for this scholarship is Wednesday 14 April, 2027",
      "2027-04-14", "2027-04-14")
    checkCall("finder-6346", "WH Revis Article 26 Scholarship. Seeking asylum in the UK. 2027/28 academic year will close on the 30 June 2027. Apply now",
      "2027-06-30", "2027-06-30")
    checkCall("finder-6341", "Sanctuary Scholarship. Seeking asylum in the UK. Undergraduate degree course at DMU starting in September 2027. Applications are now open and close at 9am, 10 May 2027",
      "2027-05-10", "2027-05-10T09:00:00+01:00")
    checkCall("finder-6348", "Sheffield Hallam University Sanctuary Scholarship. Applications for 2027/2028 are now open. Must be submitted by midnight on the 20 June 2027",
      "2027-06-20", "2027-06-20")
    checkCall("finder-6351", "University of Chester’s Sanctuary Award. Seeking sanctuary in the UK. Applications for 2027-28 are now open. 23:59 on Friday, 21st May 2027",
      "2027-05-21", "2027-05-21T23:59:00+01:00")
    checkCall("finder-6339", "Undergraduate Sanctuary Scholarship. University of Bath. Asylum seeker living in the UK. Complete the application form to apply for the scholarship. 2027 Sanctuary Scholarship applications is 5pm on 30 April 2027",
      "2027-04-30", "2027-04-30T17:00:00+01:00")
    checkCall("finder-6350", "York St John University. 2027 Sanctuary Scholarship are now open. Live within commuting distance. Applications will close at 11.59pm on Tuesday 20 April 2027",
      "2027-04-20", "2027-04-20T23:59:00+01:00")
    checkCall("finder-6343", "Newcastle University Sanctuary Scholarships. Commences September 2027. Applicants must hold an offer from Newcastle University. Closing date for applications is Friday 9 April 2027. Downloading and completing our form",
      "2027-04-09", "2027-04-09")
    checkCall("finder-6344", "2027/28 UG Sanctuary Scholarships. Undergraduate Sanctuary Scholarship for September 2027. Currently seeking asylum in the UK. APPLY NOW. Applications will close at 17:00 on Friday 23 April 2027",
      "2027-04-23", "2027-04-23T17:00:00+01:00")
  }

  test("undergraduate calls check their own intake, application route and deadline") {
    checkCall("finder-6457", "International Undergraduate Scholarship. Overseas fee status. Application period opens Monday 17 August 2026. Application period closes Wednesday 27 January 2027",
      "2027-01-27", "2027-01-27")
    checkCall("finder-6036", "Birmingham Law School Centenary Scholars Award. Study level Undergraduate. LLB programmes in 2027/28. Application deadline 23 April 2027. Apply now",
      "2027-04-23", "2027-04-23")
    checkCall("finder-6042", "Transform Together Scholarships. Now accepting scholarship applications for courses starting in September 2027. Undergraduate scholarships apply to the first year. Deadline for submitting your scholarship application is 31 May 2027",
      "2027-05-31", "2027-05-31")
    checkCall("finder-4679", "Émile Boutmy scholarship. Total exemption or an exemption. Applicants from foreign secondary schools must indicate their interest. Deadline for undergraduate programme (applicants from foreign secondary schools): January 13, 2027",
      "2027-01-13", "2027-01-13")
    checkCall("finder-688", "Stipendium Hungaricum. Deadline for the 2027/2028 academic year extended to 1 February 2027, 2 p.m. (CET). Submit your application",
      "2027-02-01", "2027-02-01T14:00:00+01:00")
    checkCall("finder-5822", "Bachelor of Hotel Management. ICP Connect Scholarship. VIVES Noord. Applications open: 10/11/2026. Application deadline: 31/01/2027. Apply now",
      "2027-01-31", "2027-01-31")
    checkCall("finder-5823", "Bachelor of Applied Computer Science. ICP Connect Scholarship. Thomas More campus Geel. Applications open: 30/10/26. Application deadline: 15/01/27. Programme duration: Sept 2027. Apply now",
      "2027-01-15", "2027-01-15")
    checkCall("finder-6176", "Juna Foundation Scholarship x Jusoor. Palestinian residing in Syria. Recognized public Syrian university. Applications Open 30 November 2026. Applications Close 17 January 2027",
      "2027-01-17", "2027-01-17")
    checkCall("finder-6321", "2027 Xiamen University New International Students Scholarships. Undergraduate, master. High school diploma. Application Period: Dec. 1, 2026 to April 30, 2027",
      "2027-04-30", "2027-04-30")
    checkCall("finder-6323", "DKU Global Leaders Full Scholarship. Fall 2027 entry term. Common Application January 4 for RD. Aid January 15 for RD. Full Scholarship Application form February 1 for RD",
      "2027-01-04", "2027-01-04")
    checkCall("finder-6180", "Daughters for Life Foundation. DFL Scholarship Application Period (2027/2028). Application Opens: November 10, 2026. Application Closes: January 22, 2027. Undergraduate Scholarships York University",
      "2027-01-22", "2027-01-22")
    checkCall("finder-6175", "HessenFonds Scholarships. Refugee students, doctoral students or researchers. Current call for proposals at Marburg University runs until January 15, 2027. Funding from April 1, 2027",
      "2027-01-15", "2027-01-15")
    checkCall("finder-6205", "International Undergraduate Scholarship. Nusa Putra University. 100% Tuition Fee waiver. S1 Genusian Scholarship 01 November 2026 – 31 December 2026",
      "2026-12-31", "2026-12-31")
  }

  test("undergraduate grants and competitions distinguish registration, admission and funding cutoffs") {
    checkCall("finder-6174", "طلبة الشتات الفلسطيني · المنح الدراسية الكاملة المقدمة من حكومة جمهورية الصين الشعبية · (CSC) للعام الدراسي 2027/2028 · درجة البكالوريوس: الطب والهندسة · تعبئة الطلب الإلكتروني الخاص بالدائرة · آخر موعد لتقديم الطلبات يوم الخميس الموافق 14 / 1 / 2027",
      "2027-01-14", "2027-01-14")
    checkCall("finder-6188", "German Scholarship Program · outstanding Israeli and Palestinian students · undergraduate and graduate students · German-language proficiency of at least B2 · HSF Jerusalem Office · 15.12.2026-31.01.2027 for a start date of 01.04.2027",
      "2027-01-31", "2027-01-31")
    checkCall("finder-6224", "Carnegie Mellon University Qatar · undergraduate degree programs · Apply now! · Regular Decision, Admission 2027 January 15 Application Deadline February 01 QF Need-based Grant Application",
      "2027-01-15", "2027-01-15")
    checkCall("finder-6432", "RUDN Open Olympiad for Foreign Citizens · Registration is now open · Bachelor’s degree · significant tuition discount · 3 december 2026 - 14 january 2027 Registration (active)",
      "2027-01-14", "2027-01-14")
    checkCall("finder-6461", "МЕЖДУНАРОДНЫЕ ОЛИМПИАДЫ СПбГУ · за счет бюджетных ассигнований · поступление на программы бакалавриата · 02.11.2026−05.02.2027 Сроки приема документов · до 5 февраля 2027 года",
      "2027-02-05", "2027-02-05")
    checkCall("finder-729", "Supporting Palestinian Women · 2027/28 Salam Scholarships Call Is Now Open · 2 x Undergraduate students · Applications for the Salam Scholarships 2027/28 close on Friday 15 January 2027 (23:59 UK time)",
      "2027-01-15", "2027-01-15T23:59:00Z")
    checkCall("scholarpal-1aac548d94c7930e0f01b76b", "Supporting Palestinian Women · 2027/28 Salam Scholarships Call Is Now Open · 2 x Undergraduate students · Applications for the Salam Scholarships 2027/28 close on Friday 15 January 2027 (23:59 UK time)",
      "2027-01-15", "2027-01-15T23:59:00Z")
  }

  test("post-award conditions do not announce closure of the current application round") {
    checkCall("finder-6318", "Shanghai Government Scholarship for International Students (2027 Intake) · Type A (Full Scholarship) · Type B (Partial Scholarship) · undergraduate, master’s, and doctoral · Application Period: December 1, 2026 – April 30, 2027 · uploaded to the online application system",
      "2027-04-30", "2027-04-30")
    checkCall("finder-6340", "Brunel Sanctuary Scholarship 2027/8 · seeking asylum in the UK · Deadline : 23 April 2027 at 12am · Undergraduate · Submit an application form · Must have applied to study at Brunel for the 2027/28 academic year",
      "2027-04-23", "2027-04-23T00:00:00+01:00")
  }

  test("Aarhus doctoral calls pin each funded project and preserve the stated Danish cutoff") {
    checkCall("finder-6470", "Environmental Risk Prediction · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 03 January 2027 23:59 CET",
      "2027-01-03", "2027-01-03T23:59:00+01:00")
    checkCall("finder-6471", "Physical AI for Adaptive Robot Manipulation · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 04 January 2027 at 23:59 CET",
      "2027-01-04", "2027-01-04T23:59:00+01:00")
    checkCall("finder-6472", "High-Phytase Maize · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 05 January 2027 CET",
      "2027-01-05", "2027-01-05")
    checkCall("finder-6473", "agricultural vulnerability to drought-heatwave events · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 10 January 2027 23:59 CET",
      "2027-01-10", "2027-01-10T23:59:00+01:00")
    checkCall("finder-6474", "insect frass as biobased inputs · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 14 January 2027 23:59 CET",
      "2027-01-14", "2027-01-14T23:59:00+01:00")
    checkCall("finder-6475", "biogas production from hydrothermal liquefaction · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 15 January 2027 23:59 CET",
      "2027-01-15", "2027-01-15T23:59:00+01:00")
    checkCall("finder-6476", "Human Perception and Instrumental Flavour Analysis · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 15 January 2027 23:59 CET",
      "2027-01-15", "2027-01-15T23:59:00+01:00")
    checkCall("finder-6477", "Farm and Landscape Decision-Making · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 15 January 2027 23:59 CET",
      "2027-01-15", "2027-01-15T23:59:00+01:00")
    checkCall("finder-6478", "micropollutant removal from impaired waters · Applicants are invited for three PhD scholarships · Aarhus University · link to submit your application · Application deadline is 30 January 2027 23:59 CET",
      "2027-01-30", "2027-01-30T23:59:00+01:00")
    checkCall("finder-6479", "Physical AI & Robot Learning · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 31 January 2027 23:59 CET",
      "2027-01-31", "2027-01-31T23:59:00+01:00")
    checkCall("finder-6480", "Composable Foundation Model Inference · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 31 January 2027 at 23:59 CET",
      "2027-01-31", "2027-01-31T23:59:00+01:00")
    checkCall("finder-6481", "Aerodynamic Control of Long-Span Bridge Decks · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 31 January 2027 at 23:59 CET",
      "2027-01-31", "2027-01-31T23:59:00+01:00")
    checkCall("finder-6482", "fluorescence imaging of benthic fauna · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 12 February 2027 at 23:59 CET",
      "2027-02-12", "2027-02-12T23:59:00+01:00")
    checkCall("finder-6483", "prediction of coastal structure deterioration · Applicants are invited for a PhD fellowship/scholarship · Aarhus University · link to submit your application · Application deadline is 18 February 2027 at 23:59 CET",
      "2027-02-18", "2027-02-18T23:59:00+01:00")
  }

  test("UK graduate funding distinguishes morning, evening and prerequisite application deadlines") {
    checkCall("finder-1544", "St Leonard's Masters Scholarship (International students) · Application period opens Monday 17 August 2026 · Application period closes Wednesday 3 February 2027 · Entry 2027",
      "2027-02-03", "2027-02-03")
    checkCall("finder-5613", "Dr Mai Yamani Scholarship · now open for the 2027/28 academic year · Deadline date 12 February 2027 · apply for this scholarship via the admissions portal · 11:59 AM (UK local time) on 12 February 2027",
      "2027-02-12", "2027-02-12T11:59:00Z")
    checkCall("finder-5614", "Felix Non-Indian Scholarship · developing country for entry in September 2027 · Deadline date 26 February 2027 · apply for this scholarship via the admissions portal · 11:59 AM (UK local time) on 26 February 2027",
      "2027-02-26", "2027-02-26T11:59:00Z")
    checkCall("finder-6269", "Salah Al-Hejailan Law Scholarship · offer of study for the 2027/28 academic year · Deadline date 12 March 2027 · apply for this scholarship via the admissions portal · 11:59am (UK local time) on 12 March 2027",
      "2027-03-12", "2027-03-12T11:59:00Z")
    checkCall("finder-6385", "AHRC Doctoral Landscape Awards · for entry in September 2027 · Deadline date 29 January 2027 · apply for this scholarship via the admissions portal · 11:59 AM (UK local time) on 29 January 2027",
      "2027-01-29", "2027-01-29T11:59:00Z")
    checkCall("finder-6386", "CAMHRA Masters Scholarships · 2027/2028 Master’s Scholarships (MA and MRes) · Deadline date 26 March 2027 · apply for this scholarship via the admissions portal · 11:59 AM UK local time on 26 March 2027",
      "2027-03-26", "2027-03-26T11:59:00Z")
    checkCall("finder-6387", "Shapoorji Pallonji Scholarships · Zoroastrian Studies · Deadline date 19 February 2027 · apply for this scholarship via the admissions portal · 11:59 AM (UK local time) on 19 February 2027",
      "2027-02-19", "2027-02-19T11:59:00Z")
    checkCall("finder-6179", "Call for applications: SOAS Gaza Virtual Fellowship Programme · academics affiliated with Gaza's universities · email your completed application · application deadline is 11:59pm (UK time) on 20 January 2027",
      "2027-01-20", "2027-01-20T23:59:00Z")
    checkCall("finder-6349", "Warwick Postgraduate Taught Sanctuary Scholarships · (2027 entry) are now open · asylum application · 18:00 on Wednesday 31st March 2027 · postgraduate course by 31 March 2027",
      "2027-03-31", "2027-03-31T18:00:00+01:00")
    checkCall("finder-976", "Ada Lovelace PhD Scholarship in Computational and Data Science · Academic year 2027/2028 · Application deadline 11/01/2027 · If supported, submit a PhD application via Imperial’s online portal by 11 January 2027 · clearly stating you wish to be considered",
      "2027-01-11", "2027-01-11")
    checkCall("finder-683", "School of Public Health Master's Scholarships · Academic year 2027/2028 · Applications are welcomed · before submitting their scholarship application · Application deadline Friday 30 April 2027 at 23:59 (UK local time)",
      "2027-04-28", "2027-04-30T23:59:00+01:00")
  }

  test("ICP Connect applications match the specific Belgian masters programme and window") {
    checkCall("finder-5824", "Master of Aquaculture (IMAQUA) · ICP Connect Scholarship · Applications open: 01/10/26 · Application deadline: 28/02/27 · Programme duration: Sept 2027 · Apply Now",
      "2027-02-28", "2027-02-28")
    checkCall("finder-5825", "Master of Science in Food Technology · ICP Connect Scholarship · Applications open: 12/10/26 · Application deadline: 01/02/27 · Programme duration: Sept 2027 · Apply Now",
      "2027-02-01", "2027-02-01")
    checkCall("finder-5826", "Marine and Lacustrine Science and Management · ICP Connect Scholarship · Applications open: 01/11/26 · Application deadline: 01/02/27 · Programme duration: Sept 2027 · Apply Now",
      "2027-02-01", "2027-02-01")
    checkCall("finder-5827", "Transportation Sciences - Road Safety · ICP Connect Scholarship · Applications open: 15/10/26 · Application deadline: 01/02/27 · Programme duration: Sept 2027 · Apply Now",
      "2027-02-01", "2027-02-01")
    checkCall("finder-5828", "Nutrition and Food Systems · ICP Connect Scholarship · Applications open: 01/10/26 · Application deadline: 28/02/27 · Programme duration: Sept 2027 · Apply Now",
      "2027-02-28", "2027-02-28")
    checkCall("finder-5829", "Sustainable Land Management · ICP Connect Scholarship · Applications open: 01/11/26 · Application deadline: 01/02/27 · Programme duration: Sept 2027 · Register at UGent Register at VUB",
      "2027-02-01", "2027-02-01")
  }

  test("joint masters evidence uses funded rounds instead of later self-financed deadlines") {
    checkCall("finder-1154", "2027-2029 cohort of the EESIC EMJM is now open · APPLY HERE · deadline to apply is 18 January 2027 - 23:59 CET · final merit ranking will be awarded scholarships",
      "2027-01-18", "2027-01-18T23:59:00+01:00")
    checkCall("finder-1158", "Sports Ethics and Integrity Scholarship (MAiSI) · Applications open 8 October 2026, 12.00 (CET) · Application deadline 1 February 2027, 12.00 (CET) · automatically considered for the EMJM",
      "2027-02-01", "2027-02-01T12:00:00+01:00")
    checkCall("finder-2841", "LAWGID · applications are now open · academic year 2027/2028 · Application period is from 1st of December 2026 until 15th of February 2027 · Erasmus Mundus scholarships are available to selected candidates",
      "2027-02-15", "2027-02-15")
    checkCall("finder-2859", "Applications are Open for the EMLDS 2027–2029 Cohort · exclusively for candidates applying for Erasmus Mundus Joint Master (EMJM) scholarships · Opening: 24 November 2026, 00:00 (WET) · Deadline: 29 January 2027, 23:59 (WET)",
      "2027-01-29", "2027-01-29T23:59:00Z")
    checkCall("finder-2885", "MIPDaL) for the academic year 2027/2028 · Erasmus Mundus scholarship · documents must be submitted in full by January 15th · scholarship holders and “early birds” will be on 15th January 2027 · APPLY",
      "2027-01-15", "2027-01-15")
    checkCall("finder-2888", "FilmMemory is aimed · Application for 2027-2029 now open · Open application form · qualified for Erasmus Mundus Scholarships · submitted by 20 January 2027 at 11:59 PM (CET)",
      "2027-01-20", "2027-01-20T23:59:00+01:00")
    checkCall("finder-2901", "REPLAY Game Design Masters · 7 October 2026 – 8 January 2027 · Applications for the 4th intake are open until 8 January 2027 · eligible for an Erasmus Mundus scholarship · Apply now",
      "2027-01-08", "2027-01-08")
    checkCall("finder-4810", "Mastergeotech · Applications for Erasmus Mundus Scholarships 2027 Are Now Open · Deadline for scholarship application: January 7, 2027 · eligibility and selection criteria",
      "2027-01-07", "2027-01-07")
    checkCall("finder-4982", "ILSPSD (2027–2029) · EMJM Scholarship is open until 4 January 2027 (23:59 CET) · Self-funded students can apply until 31 March 2027",
      "2027-01-04", "2027-01-04T23:59:00+01:00")
    checkCall("finder-4989", "MyLIVE Application is now open · 2027-28 (M2, 1-year) and 2027-29 (M1+M2, 2-year) · Master LIVE, is open until January 20, 2027 · EMJM label allows LIVE to grant scholarships",
      "2027-01-20", "2027-01-20")
    checkCall("finder-6129", "CYBERSURE · Application is open for intake 2027 · offering full scholarships and partial scholarships · November 16th. 2026 from 09:00 AM (GMT +1) · January 4th. 2027 23:59 PM (GMT +1) · Apply now!",
      "2027-01-04", "2027-01-04T23:59:00+01:00")
    checkCall("finder-6259", "MemBioMed · Erasmus Mundus scholarships available · 2027-2029 Cohort · December 1st, 2026 Opening of the Application Period · February 28th, 2027 Application deadline for Partners Countries (11:59PM, Paris time)",
      "2027-02-28", "2027-02-28T23:59:00+01:00")
  }

  test("undergraduate aid without a published cutoff needs current evidence") {
    val calls = Seq(
      ("finder-2553", "2027-05-29", "Sydney International Undergraduate Academic Excellence Scholarship. 100% tuition fees and SSAF. Currently open N/A How to apply Applications for Semester 1, 2027 are now closed. Applications are welcome from students commencing their studies in Semester 2, 2027. Completion of an online application form. " + rules("finder-2553")("award_conditions")(0).str),
      ("finder-2414", "2027-01-07", "Gaza Scholarship. University of the People is offering scholarships. Students residing in, or originally from, Gaza. A bachelor’s degree online. Students may apply online and do not need to complete a separate scholarship application."),
      ("finder-5672", "2027-01-08", "Women in Engineering Leadership Scholarship. Female international students. Hawthorn campus for the first time in 2027. 30 per cent off. Bachelor of Engineering (Honours). No extra application needed. We automatically consider you.")
    )
    for ((id, date, evidence) <- calls) {
      val rule = rules(id)
      val source = Domain.scholarship(Obj("id" -> id, "source_id" -> "finder", "source_record_id" -> id,
        "title" -> rule("match")("title"), "source_url" -> ("https://example.org/" + id),
        "cycle" -> "2027 application cycle", "deadline" -> date, "fetched_at" -> now.toString))
      val verified = Verification.fromHtml(source, rule, evidence, now)
      assertEquals(Catalog.applicationState(verified, now), "open")
      assertEquals(verified("open_evidence"), Str("rolling"))
      if (id == "finder-2553") {
        for (change <- Seq(evidence.replace("Semester 2", "Semester 1"),
            evidence.replace("open N/A", "open 29 May"), evidence + " The scholarship is not available.")) {
          assertEquals(Verification.fromHtml(verified, rule, change, now)("official_verified_at"), Null)
        }
      }
      assertEquals(verified("deadline"), Null)
      assertEquals(verified("deadline_confidence"), Str("unknown"))
      assertEquals(Verification.fromHtml(verified, rule, evidence, now), verified)
      val later = Instant.parse("2027-01-02T00:00:00Z")
      assertEquals(Verification.fromHtml(verified, rule, evidence, later)("official_verified_at"), Null)
      for (text <- Seq("Apply now", evidence + " Applications have closed.")) {
        assertEquals(Verification.fromHtml(verified, rule, text, now)("official_verified_at"), Null)
      }
      val other = Json.merge(source, Obj("cycle" -> "2028 application cycle"))
      assertEquals(Verification.fromHtml(other, rule, evidence, now), other)
    }
  }

  test("admission-linked funding preserves earlier steps and programme-specific closing times") {
    checkCall("finder-5545", "SENSS offers fully-funded student-led studentships · applications for this competition are OPEN (for studentships starting in October 2027) · deadline for your application is set by your chosen university · submit your application by 12pm GMT on Monday 11 January 2027",
      "2027-01-11", "2027-01-11T12:00:00Z")
    checkCall("finder-6168", "SENSS-CAM Studentship Competition · competition is OPEN for applications · apply via HEIApply by 9AM GMT on Wednesday 6 January 2027 · applied for a place to study at the host university by the same deadline",
      "2027-01-06", "2027-01-06T09:00:00Z")
    checkCall("finder-6060", "Bloomberg Philanthropies PhD Studentships in Cities are available for September 2027 entry · will be considered for the studentship · Geography and the Environment must be submitted by 13 January 2027 · must be submitted by 3 December 2026",
      "2027-01-13", "2027-01-13")
    checkCall("finder-6464", "Graduate Support Scheme · Graduate Financial Support Application (GFSA) is now open · study at LSE in the 2027/28 academic year · deadline to submit your GFSA is 22 April 2027",
      "2027-04-22", "2027-04-22")
    checkCall("finder-5881", "Science@Leuven Scholarship · Faculty of Science are invited to apply for the scholarship · Applications open 1 October 2026 · Application deadline 15 February 2027 · Use the KU Leuven application tool",
      "2027-02-15", "2027-02-15")
    checkCall("scholars4dev-1507", "KU Leuven Global Minds PhD Scholarships · Scholars from 29 selected countries · start the admissions process at least 2.5 months before the deadline. The call is open. Deadline: 4 February 2027",
      "2027-02-04", "2027-02-04")
  }
}
