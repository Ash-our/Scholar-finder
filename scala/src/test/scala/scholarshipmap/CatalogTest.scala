package scholarshipmap

import java.time.Instant
import munit.FunSuite
import ujson.{Arr, Obj}

object CatalogFixtures {
  val now: Instant = Instant.parse("2026-11-26T12:00:00Z")
  def award(changes: Obj = Obj()): Obj = {
    val result = Obj("id" -> "award-a-2027", "source_id" -> "official", "source_record_id" -> "a", "title" -> "Engineering Masters Scholarship",
      "provider" -> "Example University", "source_url" -> "https://example.org/award", "official_url" -> "https://example.org/award",
      "cycle" -> "2027", "countries" -> Arr("DE"), "degrees" -> Arr("master"), "fields" -> Arr("engineering"), "funding" -> "full",
      "nationalities" -> Arr("PS", "JO"), "minimum_gpa" -> 80, "gpa_scale" -> 100, "deadline" -> "2026-12-14",
      "deadline_confidence" -> "confirmed", "reported_status" -> "open", "official_verified_at" -> now.toString,
      "open_evidence" -> "accepting_applications", "identity_resolved" -> true, "fetched_at" -> now.toString)
    changes.obj.foreach { case (key, value) => result(key) = value }
    Domain.scholarship(result)
  }
  def profile(changes: Obj = Obj()): Obj = {
    val result = Obj("nationality" -> "PS", "gpa" -> 85, "gpa_scale" -> 100, "field" -> "engineering", "degree" -> "master", "preferred_countries" -> Arr("DE"))
    changes.obj.foreach { case (key, value) => result(key) = value }
    Domain.profile(result)
  }
  def placement(id: String, country: String = "DE", lon: Double = 13.4, precision: String = "city"): Obj =
    Obj("id" -> id, "name" -> s"University $id", "country" -> country, "lat" -> 52.5, "lon" -> lon, "precision" -> precision, "source_url" -> s"https://example.org/$id")
}

class CatalogTest extends FunSuite {
  import CatalogFixtures._
  test("official evidence is required, fresh, not future, and identity resolved") {
    assertEquals(Catalog.applicationState(award(), now), "open")
    Seq(Obj("official_verified_at" -> ujson.Null), Obj("official_verified_at" -> now.minusSeconds(8 * 86400).toString),
      Obj("official_verified_at" -> now.plusSeconds(301).toString), Obj("official_url" -> ujson.Null), Obj("identity_resolved" -> false))
      .foreach(changes => assertEquals(Catalog.applicationState(award(changes), now), "unverified"))
    assertEquals(Catalog.applicationState(award(Obj("official_verified_at" -> now.minusSeconds(7 * 86400).toString)), now), "open")
    assertEquals(Catalog.applicationState(award(Obj("official_verified_at" -> now.plusSeconds(300).toString)), now), "open")
  }
  test("explicit closed, confirmed expired and upcoming dates have precedence") {
    assertEquals(Catalog.applicationState(award(Obj("reported_status" -> "closed", "opens_at" -> "2027-01-01")), now), "closed")
    assertEquals(Catalog.applicationState(award(Obj("deadline" -> "2026-11-25")), now), "closed")
    assertEquals(Catalog.applicationState(award(Obj("opens_at" -> "2027-01-01", "official_verified_at" -> ujson.Null)), now), "upcoming")
    assertEquals(Catalog.applicationState(award(Obj("deadline" -> "2026-11-25", "deadline_confidence" -> "estimated")), now), "open")
  }
  test("date-only deadline covers the whole local day, without inventing an instant") {
    val local = award(Obj("deadline" -> "2026-11-26", "deadline_timezone" -> "Pacific/Honolulu"))
    assertEquals(Catalog.applicationState(local, Instant.parse("2026-11-27T09:59:59.999999Z")), "open")
    assertEquals(Catalog.applicationState(local, Instant.parse("2026-11-27T10:00:00Z")), "closed")
    assertEquals(Catalog.deadlineSortKey(local), Instant.parse("2026-11-27T09:59:59.999999Z"))
    assertEquals(local("deadline").str, "2026-11-26")
  }
  test("timestamp deadlines use offsets, fractional precision and strict expiry") {
    val record = award(Obj("deadline" -> "2026-11-26T14:00:00.123456+02:00"))
    val closing = Instant.parse("2026-11-26T12:00:00.123456Z")
    assertEquals(Catalog.applicationState(record, closing), "open")
    assertEquals(Catalog.applicationState(record, closing.plusNanos(1000)), "closed")
    assertEquals(Catalog.deadlineSortKey(record), closing)
    assertEquals(Catalog.deadlineSortKey(award(Obj("deadline" -> "2026-11-26T13:00:00", "deadline_timezone" -> "Europe/Berlin"))), now)
  }
  test("all legacy Domain-accepted date spellings project as midnight unless their length is ten") {
    Seq("20261126", "2026-11-26Z").foreach { sourceDate =>
      val closing = Instant.parse("2026-11-25T23:00:00Z")
      val record = award(Obj("deadline" -> sourceDate, "deadline_timezone" -> "Europe/Berlin", "official_verified_at" -> closing.toString))
      assertEquals(Catalog.deadlineSortKey(record), closing)
      assertEquals(Catalog.applicationState(record, closing), "open")
      assertEquals(Catalog.applicationState(record, closing.plusNanos(1000)), "closed")
      assertEquals(record("deadline").str, sourceDate)
      val opening = award(Obj("opens_at" -> sourceDate, "deadline_timezone" -> "Europe/Berlin", "official_verified_at" -> closing.toString))
      assertEquals(Catalog.applicationState(opening, closing.minusNanos(1000)), "upcoming")
      assertEquals(Catalog.applicationState(opening, closing), "open")
    }
  }
  test("opening timestamp and date-window evidence preserve confirmed closing requirement") {
    val changes = Obj("opens_at" -> "2026-11-26T18:00:00+02:00", "open_evidence" -> "date_window")
    assertEquals(Catalog.applicationState(award(changes), now), "upcoming")
    assertEquals(Catalog.applicationState(award(changes), now.plusSeconds(5 * 3600)), "open")
    assertEquals(Catalog.applicationState(award(Obj("opens_at" -> "2026-09-01", "open_evidence" -> "date_window", "deadline_confidence" -> "estimated")), now), "unverified")
  }
  test("map de-duplicates awards and university identifiers without inventing coordinates") {
    val record = award(Obj("countries" -> Arr("DE", "NL"), "placements" -> Arr(placement("a"), placement("b"), placement("country", precision = "country"))))
    val second = award(Obj("id" -> "unknown", "identity_resolved" -> false, "placements" -> Arr(placement("a"))))
    val result = Catalog.mapGroups(Seq(record, second), now)
    assertEquals(result("opportunity_count").num.toInt, 1)
    assertEquals(result("unverified_listing_count").num.toInt, 1)
    assertEquals(result("placement_count").num.toInt, 4)
    assertEquals(result("countries")(0), Obj("country" -> "DE", "listing_count" -> 2, "confirmed_count" -> 1, "university_count" -> 2, "unlocated_count" -> 0))
    assertEquals(result("countries")(1)("unlocated_count").num.toInt, 1)
    assertEquals(result("groups")(0)("scholarship_ids"), Arr("award-a-2027", "unknown"))
    assertEquals(result("groups")(0)("confirmed_scholarship_ids"), Arr("award-a-2027"))
    assertEquals(result("groups")(0)("confirmed_count").num.toInt, 1)
    assertEquals(result("groups")(0)("unverified_count").num.toInt, 1)
  }
  test("public projection retains provenance and does not mutate stored record") {
    val record = award()
    val result = Catalog.publicRecord(record, now)
    assertEquals(result("source_url"), record("source_url"))
    assertEquals(result("application_state").str, "open")
    assert(!record.obj.contains("application_state"))
  }
}
