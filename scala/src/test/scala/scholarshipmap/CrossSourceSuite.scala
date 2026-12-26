package scholarshipmap

class CrossSourceSuite extends munit.FunSuite {
  import CrossSource._

  private val a = Listing("a", "finder", "Salam Scholarships for Palestinian women (Ulster University)",
    "Ulster University", "https://www.ulster.ac.uk/awards/salam/?utm_source=ref", "2027 application cycle",
    "2027-01-15T23:59:00Z", Seq("bachelor", "master"))
  private val b = Listing("b", "scholarpal", "Ulster University – Salam Scholarships", "Ulster University",
    "http://ulster.ac.uk/awards/salam", "", "2027-01-15", Seq("bachelor"))

  private def matchPair(left: Listing, right: Listing) = candidate(prepare(left), prepare(right))

  test("different wording, URL variants and a missing cycle yield one ordered review pair") {
    val pair = matchPair(a, b).get
    assertEquals(pair, matchPair(b, a).get)
    assertEquals(pair.left_id -> pair.right_id, "a" -> "b")
    assertEquals(pair.reason, "official_url")
    assertEquals(pair.deadline, "same_day")
    assertEquals(pair.cycle, "unknown")
    assertEquals(matchPair(a, b.copy(deadline = "2027-01-18")).get.deadline, "different_days")
  }

  test("compatible years and strong title and provider evidence can bridge different sites") {
    val x = a.copy(title = "DTU Tuition Fee Waivers for Non-EU Master’s Students", provider = "Technical University of Denmark")
    val y = b.copy(title = "DTU tuition fee waivers for non-EU/EEA master's students", provider = "The Technical University of Denmark",
      official_url = "https://other.org/students", cycle = "September 2027", deadline = "")
    val pair = matchPair(x, y).get
    assertEquals(pair.reason, "title_provider")
    assertEquals(pair.cycle, "same_year")
    assertEquals(pair.deadline, "unknown")
    assert(matchPair(x, y.copy(provider = "Other Institute")).isEmpty)
    assert(matchPair(x, y.copy(cycle = "")).isEmpty)
  }

  test("matching host, day and distinctive name work without provider data") {
    val x = a.copy(title = "Hope Fund", provider = "Amideast", official_url = "https://www.amideast.org/hope-fund/?country=west-bank")
    val y = b.copy(title = "About the Hope Fund", provider = "", official_url = "https://amideast.org/our-work/hope-fund")
    assertEquals(matchPair(x, y).get.reason, "title_host_deadline")
    assert(matchPair(x, y.copy(deadline = "")).isEmpty)
    assert(matchPair(x, y.copy(title = "Hope Scholars Internship")).isEmpty)
  }

  test("reject known different intakes, years, degree tracks and sources without distinct identities") {
    for (other <- Seq(b.copy(cycle = "2028/29"), b.copy(deadline = "2026-01-15"), b.copy(degrees = Seq("phd")),
        b.copy(id = a.id), b.copy(source_id = a.source_id), b.copy(source_id = ""))) {
      assert(matchPair(a, other).isEmpty, other.toString)
    }
    assert(matchPair(a.copy(cycle = "Spring 2027"), b.copy(cycle = "Fall 2027")).isEmpty)
    assert(matchPair(a.copy(title = a.title + " 2026/27"), b.copy(title = b.title + " 2027-28")).isEmpty)
  }

  test("a shared portal, generic titles or the same institution alone never suffice") {
    assert(matchPair(a, b.copy(title = "Ulster University — Excellence Scholarships")).isEmpty)
    assert(matchPair(a.copy(title = "International Scholarship"), b.copy(title = "International Scholarship")).isEmpty)
    for (url <- Seq("https://example.com/", "not a URL", "/same/path", "ftp://example.com/apply")) {
      assert(matchPair(a.copy(official_url = url, provider = ""), b.copy(official_url = url, provider = "")).isEmpty)
    }
    for ((first, second) <- Seq("?award=1" -> "?award=2", "#/award/1" -> "#/award/2")) {
      val url = "https://school.edu/apply"
      assert(matchPair(a.copy(official_url = url + first), b.copy(official_url = url + second)).isEmpty)
    }
  }

  test("different months and different scholarship names on an institution page remain separate") {
    assert(matchPair(a.copy(cycle = "January 2027"), b.copy(cycle = "September 2027")).isEmpty)
    assert(matchPair(a.copy(title = "Biology Merit Scholarship"), b.copy(title = "Physics Merit Scholarship")).isEmpty)
  }

  test("a full programme name can corroborate a host and date even when one page is a home page") {
    val x = a.copy(title = "Joint Master in Groundwater and Global Change (2027–29)", provider = "")
    val y = b.copy(title = "Groundwater and Global Change – Impacts and Adaptation", provider = "",
      official_url = "https://ulster.ac.uk/")
    assertEquals(matchPair(x, y).get.reason, "title_host_deadline")
    assert(matchPair(x, y.copy(deadline = "")).isEmpty)
  }

  test("a provider and day support a full name contained in a longer title") {
    val x = a.copy(title = "Royal Northern Institute Fellowship for Applied Computing", official_url = "")
    val y = b.copy(title = "Royal Northern Institute Fellowships", official_url = "")
    assertEquals(matchPair(x, y).get.reason, "title_provider")
    assert(matchPair(x, y.copy(title = "Royal Northern Prize")).isEmpty)
  }

  test("Arabic titles and names retain meaningful words") {
    val x = a.copy(title = "منحة الأمل للطلبة", provider = "جامعة القدس", official_url = "")
    val y = b.copy(title = "منحة الأمل للطلبة 2027", provider = "جامعة القدس", official_url = "")
    assertEquals(matchPair(x, y).get.reason, "title_provider")
  }
}
