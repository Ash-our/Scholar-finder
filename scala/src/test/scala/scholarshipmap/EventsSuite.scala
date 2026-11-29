package scholarshipmap

import ujson.{Arr, Obj}

class EventsSuite extends munit.FunSuite {
  import DomainTestData._

  // Captured independently with legacy Pydantic model_dump(mode="json") and
  // json.dumps(sort_keys=True, ensure_ascii=False), Python 3.13, 2026-11-29.
  test("event content identity matches the legacy Python golden fixture") {
    val record = Domain.scholarship(award)
    assertEquals(Events.contentHash(record), "2d46b6ef8468956f53b8af15bb14ccbdc31293f1c6807b50d7eb6c3d0ea7fcb7")
    assertEquals(Events.make(record, now)("event_id").str, "2821345ee4678526ed305f6b0c1d31482d58ee53c265744816f5f31b955ff78d")
  }

  test("legacy canonical JSON preserves Unicode, control escapes, float spelling and datetime offsets") {
    val input = award
    input("title") = "منحة بحثية 🌍 / \"أهلاً\"\nالسطر الثاني"
    input("minimum_gpa") = 0.00001
    input("gpa_scale") = 4
    input("official_verified_at") = "2026-11-26T14:00:00.1234+02:00"
    input("placements") = Arr(Obj("id" -> "x", "name" -> "Berlin", "country" -> "de", "lat" -> 52, "lon" -> 13.4, "precision" -> "city", "source_url" -> "https://example.org/berlin"))
    val record = Domain.scholarship(input)
    assertEquals(Events.contentHash(record), "66d53a6a5dd59391f7e59f6e71cc8aed6d2fb1ab953394783f0c2d97cfb7cba7")
    assertEquals(Events.make(record, now)("event_id").str, "47aa4e250c2d36d5dabd09971c3212d1c9a8b3ce25417cd58d230694d3aad443")
  }

  test("storage timestamps and fetched time do not change source content identity") {
    val record = Domain.scholarship(award)
    val changed = Obj.from(record.obj)
    changed("fetched_at") = "2030-01-01T00:00:00Z"
    Domain.storageFields.foreach(key => changed(key) = ujson.Null)
    changed("added_at") = now.toString
    changed("last_event_id") = "stored"
    assertEquals(Events.contentHash(changed), Events.contentHash(record))
    assertEquals(Events.make(record, now)("event_id"), Events.make(record, now)("event_id"))
    assertNotEquals(Events.make(record, now)("event_id"), Events.make(record, now.plusSeconds(1))("event_id"))
    assertNotEquals(Events.make(record, now)("event_id"), Events.make(record, now, runId = Some("replay-a"))("event_id"))
  }

  test("optional migration golden corpus preserves the real legacy catalogue hashes") {
    val file = sys.env.get("SM_LEGACY_HASH_FIXTURES")
    assume(file.nonEmpty, "Set SM_LEGACY_HASH_FIXTURES to an independently captured legacy JSONL corpus")
    val rows = java.nio.file.Files.readString(java.nio.file.Paths.get(file.get), java.nio.charset.StandardCharsets.UTF_8).linesIterator.filter(_.nonEmpty).toVector
    assert(rows.nonEmpty)
    rows.foreach { line =>
      val expected = ujson.read(line)
      val record = Domain.scholarship(expected("record"))
      assertEquals(record, expected("record"), record("id").str)
      assertEquals(Events.contentHash(record), expected("hash").str, record("id").str)
      assertEquals(Events.make(record, now)("event_id").str, expected("event_id").str, record("id").str)
    }
  }
}
