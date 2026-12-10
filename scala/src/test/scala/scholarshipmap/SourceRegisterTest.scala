package scholarshipmap

import munit.FunSuite

class SourceRegisterTest extends FunSuite {
  test("every registered source runs by default with a positive limit and an allowed host") {
    val ids = SourceRegister.sources.map(_("id").str)
    assertEquals(ids.distinct.size, 14)
    assertEquals(ids.size, ids.distinct.size)
    assertEquals(ids.toSet, collectors.Adapters.defaultSources.toSet)
    assertEquals(ids.toSet, collectors.Adapters.limits.keySet)
    SourceRegister.sources.foreach { source =>
      val id = source("id").str
      val url = java.net.URI.create(source("url").str)
      assert(source("adapter").bool && source("name").str.nonEmpty)
      assert(collectors.Adapters.limits(id) > 0)
      assertEquals(url.getScheme, "https")
      assert(collectors.Adapters.hosts(id, Settings().root).contains(url.getHost))
    }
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
