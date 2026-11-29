package scholarshipmap

import munit.FunSuite
import ujson.{Arr, Obj}

class MatchingTest extends FunSuite {
  import CatalogFixtures._
  test("known nationality exclusions take precedence and unknown nationality stays potential") {
    val mismatch = Matching.recommend(award(), profile(Obj("nationality" -> "CA")))
    assert(!mismatch("compatible").bool)
    assertEquals(mismatch("status").str, "excluded")
    assertEquals(mismatch("excluded_reasons"), Arr("الجنسية لا تطابق الجنسيات المذكورة"))
    assert(!Matching.recommend(award(Obj("nationalities" -> Arr("*"), "excluded_nationalities" -> Arr("PS"))), profile())("compatible").bool)
    assertEquals(Matching.recommend(award(Obj("nationalities" -> Arr())), profile())("status").str, "potential")
  }
  test("GPA exact boundary passes; scales are not converted linearly") {
    assert(Matching.recommend(award(), profile(Obj("gpa" -> 80)))("compatible").bool)
    assert(!Matching.recommend(award(), profile(Obj("gpa" -> 79.9)))("compatible").bool)
    val scale = Matching.recommend(award(), profile(Obj("gpa" -> 3.9, "gpa_scale" -> 4)))
    assert(scale("compatible").bool)
    assert(scale("uncertainties").arr.exists(_.str.contains("مقياس")))
    assertEquals(Matching.recommend(award(), profile(Obj("gpa" -> ujson.Null)))("status").str, "potential")
  }
  test("country preference changes rank, not eligibility, and all-fields receives reduced score") {
    val other = Matching.recommend(award(), profile(Obj("preferred_countries" -> Arr("GB"))))
    assert(other("compatible").bool)
    assertEquals(other("score").num, 70.0)
    assertEquals(Matching.recommend(award(), profile())("score").num, 100.0)
    val all = award(Obj("fields" -> Arr("all")))
    assertEquals(Matching.recommend(all, profile())("score").num, 75.5)
    assertEquals(Matching.recommend(all, profile(Obj("preferred_countries" -> Arr())))("score").num, 65.0)
    assertEquals(Matching.recommend(all, profile(Obj("preferred_countries" -> Arr("GB"))))("score").num, 45.5)
  }
  test("missing eligibility remains potential and extra requirements are de-duplicated") {
    val result = Matching.recommend(award(Obj("degrees" -> Arr(), "fields" -> Arr(), "minimum_gpa" -> ujson.Null,
      "extra_requirements" -> Arr("مقابلة", "مقابلة"))), profile())
    assert(result("compatible").bool)
    assertEquals(result("status").str, "potential")
    assertEquals(result("uncertainties").arr.count(_.str == "مقابلة"), 1)
    assertEquals(result("score").num, 30.0)
  }
}
