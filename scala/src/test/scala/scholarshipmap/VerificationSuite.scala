package scholarshipmap

import java.nio.file.Paths
import java.time.Instant
import scholarshipmap.collectors.{Adapters, Json, Verification}
import ujson.{Arr, Null, Obj, Str}

class VerificationSuite extends munit.FunSuite {
  private val now = Instant.parse("2026-11-26T12:00:00Z")
  private def award: Obj = Domain.scholarship(DomainTestData.award)
  private def rule: Obj = Obj("url" -> "https://example.org/award", "match" -> Obj("cycle" -> "2027", "deadline" -> "2026-12-14"), "patterns" -> Arr("Engineering Masters", "2027", "14 December 2026", "Applications are open"))
  private val html = "<main>Engineering Masters 2027. Applications are open. Deadline 14 December 2026.</main>"
  test("verification requires matching source call identity and full official text") {
    val fresh = Json.copy(award); fresh("official_verified_at") = Null
    val verified = Verification.fromHtml(fresh, rule, html, now)
    assert(verified("official_verified_at") != Null); assertEquals(verified("reported_status"), Str("open")); assert(verified("verification_note").str.contains(Json.sha256(html)))
    assertEquals(Verification.fromHtml(fresh, rule, html.replace("2027", "2025"), now)("official_verified_at"), Null)
    val otherCycle = Json.copy(fresh); otherCycle("cycle") = "2028"
    assertEquals(Verification.fromHtml(otherCycle, rule, html, now), otherCycle)
    val fakeHeader = "<header>" + html + "</header><main>Different call</main>"
    assertEquals(Verification.fromHtml(fresh, rule, fakeHeader, now)("official_verified_at"), Null)
  }
  test("current closure and expired review clear prior open proof") {
    val simple = Obj("url" -> "https://example.org/award", "match" -> Obj("cycle" -> "2027"), "patterns" -> Arr("2027"))
    val closed = Verification.fromHtml(award, simple, "<main>2027. Applications are now closed.</main>", now)
    assertEquals(closed("official_verified_at"), Null); assertEquals(closed("reported_status"), Str("unknown")); assertEquals(closed("open_evidence"), Null)
    simple("review_until") = "2026-11-25T00:00:00Z"
    assertEquals(Verification.fromHtml(award, simple, html, now)("official_verified_at"), Null)
  }
  test("curation is scoped to reviewed title, cycle and source deadline") {
    val root = Paths.get("").toAbsolutePath
    val fresh = Json.copy(award); fresh("id") = "finder-5138"; fresh("source_id") = "finder"; fresh("source_record_id") = "5138"
    fresh("title") = "University of Luxembourg YADIAS Doctoral Fellowships 2027 (Young Academics Doctoral fellows IAS)"
    fresh("cycle") = "2027 application cycle"; fresh("deadline") = "2027-11-30"
    assertEquals(Enrichment.curate(fresh, root), fresh)
    fresh("cycle") = "2026 application cycle"; fresh("deadline") = "2026-12-15"; assertEquals(Enrichment.curate(fresh, root), fresh)
    fresh("deadline") = "2026-11-30"; assertEquals(Enrichment.curate(fresh, root)("deadline"), Str("2026-11-30T14:00:00+01:00"))
  }
  test("all four reviewed official seeds require successful live HTML reads") {
    val root = Paths.get("").toAbsolutePath; val seeds = Adapters.programmes(root)
    assertEquals(seeds.size, 4)
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]
    val unreachable = new scholarshipmap.collectors.PageClient { def get(url: String): String = throw new java.io.IOException("network unavailable") }
    assertEquals(Adapters.collect("official", root, unreachable, 4, now, (url, _) => errors += url).size, 0)
    assertEquals(errors.size, 4)
  }
  test("official adapter verifies each reviewed seed only after successful matching read") {
    val root = java.nio.file.Files.createTempDirectory("scala-official-fixtures-"); java.nio.file.Files.createDirectories(root.resolve("data"))
    val seed = Json.copy(award); seed("id") = "official-test-2027"; seed("source_record_id") = "test-2027"; seed("official_verified_at") = Null
    java.nio.file.Files.writeString(root.resolve("data/official-programmes.json"), ujson.write(Arr(seed)))
    java.nio.file.Files.writeString(root.resolve("data/verification-rules.json"), ujson.write(Obj("official-test-2027" -> rule)))
    val pages = new scholarshipmap.collectors.PageClient { def get(url: String): String = html }
    val records = Adapters.collect("official", root, pages, 1, now, (url, error) => throw new AssertionError(url, error))
    assertEquals(records.size, 1); assert(records.head("official_verified_at") != Null); assertEquals(records.head("open_evidence"), Str("accepting_applications"))
    val broken = Json.copy(rule); broken("patterns") = Arr()
    assertEquals(Verification.fromHtml(seed, broken, html, now)("official_verified_at"), Null)
  }
}
