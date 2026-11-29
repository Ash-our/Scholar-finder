package scholarshipmap

import java.time.Instant
import ujson.{Arr, Obj, Str, Null}

object DomainTestData {
  val now: Instant = Instant.parse("2026-11-26T12:00:00Z")
  def award: Obj = ujson.read("""{"id":"award-a-2027","source_id":"official","source_record_id":"a","title":"Engineering Masters Scholarship","provider":"Example University","source_url":"https://example.org/award","official_url":"https://example.org/award","cycle":"2027","countries":["DE"],"degrees":["master"],"fields":["engineering"],"funding":"full","nationalities":["PS","JO"],"minimum_gpa":80,"gpa_scale":100,"deadline":"2026-12-14","deadline_confidence":"confirmed","reported_status":"open","official_verified_at":"2026-11-26T12:00:00Z","open_evidence":"accepting_applications","identity_resolved":true,"fetched_at":"2026-11-26T12:00:00Z"}""").obj match {
    case fields => Obj.from(fields)
  }
  def profile: Obj = Obj("nationality" -> "PS", "gpa" -> 85, "field" -> "engineering", "degree" -> "master")
}

class DomainSuite extends munit.FunSuite {
  import DomainTestData._

  test("scholarship applies defaults, normalizes countries and retains unknown evidence") {
    val input = award
    input("countries") = Arr("de", "DE", " jo ")
    val result = Domain.scholarship(input)
    assertEquals(result("countries"), Arr("DE", "JO"))
    assertEquals(result("nationalities"), Arr("JO", "PS"))
    assertEquals(result("title_ar"), Null)
    assertEquals(result("placements"), Arr())
    assertEquals(result("added_at"), Null)
    assertEquals(input.obj.contains("title_ar"), false)
    val minimal = Domain.scholarship(Obj("id" -> "x", "source_id" -> "s", "source_record_id" -> "x", "title" -> "Award", "source_url" -> "https://example.org"))
    assertEquals(minimal("deadline"), Null)
    assertEquals(minimal("nationalities"), Arr())
    assertEquals(minimal("reported_status"), Str("unknown"))
  }

  test("strict scholarship boundary rejects extras, invalid URLs, countries, zones, dates and grades") {
    val invalid = Seq[(String, ujson.Value)]("surprise" -> Str("x"), "title" -> Str(""), "source_url" -> Str("javascript:alert(1)"), "official_url" -> Str("https://user@example.org/a"), "countries" -> Arr("XX"), "degrees" -> Arr("doctor"), "deadline_timezone" -> Str("Unknown/Timezone"), "deadline" -> Str("2026-02-30"), "fetched_at" -> Str("2026-11-26T12:00:00"), "minimum_gpa" -> ujson.Num(101), "identity_resolved" -> Obj())
    invalid.foreach { case (key, value) =>
      val input = award; input(key) = value
      intercept[IllegalArgumentException](Domain.scholarship(input))
    }
  }

  test("placement validation rejects invented out-of-range coordinates and keeps reviewed values") {
    val p = Obj("id" -> "berlin", "name" -> "Berlin", "country" -> "de", "lat" -> 52.5, "lon" -> 13.4, "precision" -> "city", "source_url" -> "https://example.org/berlin")
    val input = award; input("placements") = Arr(p)
    assertEquals(Domain.scholarship(input)("placements")(0)("country"), Str("DE"))
    p("lat") = 91
    intercept[IllegalArgumentException](Domain.scholarship(input))
  }

  test("source date validation accepts legacy ISO basic dates without changing their source text") {
    Seq("20261214", "2026-12-14Z", "2026-12-14T09:00:00+02:00").foreach { date =>
      val input = award; input("deadline") = date
      assertEquals(Domain.scholarship(input)("deadline"), Str(date))
    }
    val input = award; input("deadline_timezone") = "GMT+02:00"
    intercept[IllegalArgumentException](Domain.scholarship(input))
  }

  test("web URLs preserve source paths containing legacy quotes and Unicode") {
    val input = award
    val sourceUrl = "https://www.iefa.org/scholarships/3682/CouponBirds_\"Help_to_Save\"_Scholarship"
    input("source_url") = sourceUrl
    input("official_url") = "https://example.org/منحة بحثية?q=award"
    val result = Domain.scholarship(input)
    assertEquals(result("source_url"), Str(sourceUrl))
    assertEquals(result("official_url"), input("official_url"))
  }

  test("profiles enforce known nationality, declared grade scale, lengths and preferred countries") {
    val input = profile; input("preferred_countries") = Arr("de", "DE")
    assertEquals(Domain.profile(input)("preferred_countries"), Arr("DE"))
    assertEquals(Domain.profile(profile)("gpa_scale"), ujson.Num(100))
    Seq("nationality" -> Str("*"), "gpa" -> ujson.Num(101), "gpa_scale" -> ujson.Num(0), "field" -> Str(""), "unexpected" -> Null).foreach { case (key, value) =>
      val p = profile; p(key) = value
      intercept[IllegalArgumentException](Domain.profile(p))
    }
  }

  test("events enforce version, source identity, timestamp awareness and declared fields") {
    val event = Events.make(Domain.scholarship(award), now)
    assertEquals(Domain.event(event)("schema_version"), ujson.Num(1))
    Seq("schema_version" -> ujson.Num(2), "source_id" -> Str("other"), "observed_at" -> Str("2026-11-26T12:00:00"), "event_type" -> Str("deleted"), "extra" -> Null).foreach { case (key, value) =>
      val changed = Obj.from(event.obj); changed(key) = value
      intercept[IllegalArgumentException](Domain.event(changed))
    }
  }
}
