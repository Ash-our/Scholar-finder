package scholarshipmap

class SimilaritySuite extends munit.FunSuite {
  test("Jaccard agrees with an independent known ratio and empty sets") {
    assertEquals(Similarity.jaccard(Set("a", "b"), Set("b", "c")), 1.0 / 3)
    assertEquals(Similarity.jaccard(Set.empty, Set.empty), 0.0)
  }

  test("Unicode bigrams preserve Arabic and case folding") {
    assertEquals(Similarity.tokenSet("منحة دراسية للطلاب"), Set("منحة دراسية", "دراسية للطلاب"))
    assertEquals(Similarity.tokenSet("Straße AWARD"), Set("strasse award"))
    assertEquals(Similarity.tokenSet("A _ 1"), Set.empty[String])
  }

  test("identity requires the same precise official call, cycle and title") {
    val a = ujson.Obj("title" -> "Study award", "official_url" -> "https://example.org/award?b=2&utm_source=x&a=1", "cycle" -> "2027")
    val b = ujson.Obj("title" -> "STUDY AWARD", "official_url" -> "https://EXAMPLE.org/award/?a=1&b=2", "cycle" -> "2027")
    assert(Similarity.safeToMerge(a, b))
    b("cycle") = "2028"
    assert(!Similarity.safeToMerge(a, b))
    a("official_url") = "https://example.org/"
    b("official_url") = "https://example.org/"
    assert(!Similarity.safeToMerge(a, b))
  }

  test("exact pairs are ordered, thresholded and include the equality boundary") {
    val pairs = Similarity.exactPairs(Map("z" -> Set("a", "b"), "a" -> Set("b", "c"), "x" -> Set("d")), 1.0 / 3)
    assertEquals(pairs, Set("a" -> "z"))
    intercept[IllegalArgumentException](Similarity.exactPairs(Map.empty, 0))
  }
}
