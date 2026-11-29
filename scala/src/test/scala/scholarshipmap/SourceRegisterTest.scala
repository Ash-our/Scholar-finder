package scholarshipmap

import munit.FunSuite

class SourceRegisterTest extends FunSuite {
  test("all six live adapters and eight advisory references preserve metadata") {
    assertEquals(SourceRegister.sources.size, 14)
    assertEquals(SourceRegister.sources.filter(_("adapter").bool).map(_("id").str).toSet,
      Set("scholars4dev", "official", "finder", "iefa", "scholarpal", "amideast"))
    assertEquals(SourceRegister.sources.map(_("id").str).distinct.size, 14)
    assert(SourceRegister.sources.forall(s => s("url").str.startsWith("https://") && s("name").str.nonEmpty))
  }
  test("ISO metadata preserves all countries and established country names") {
    val countries = SourceRegister.countries.arr
    assertEquals(countries.size, 249)
    assertEquals(countries.map(_("code").str).distinct.size, 249)
    assertEquals(countries.find(_("code").str == "PS").get("name").str, "Palestine, State of")
    assertEquals(countries.map(_("name").str).toSeq, countries.map(_("name").str).toSeq.sorted)
    assertEquals(SourceRegister.degrees.size, 6)
    assert(SourceRegister.fields.contains("all"))
  }
}
