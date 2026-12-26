package scholarshipmap

import java.util.{Date, UUID}
import org.bson.Document
import ujson.{Obj, Null, Str}

class MongoRepositorySuite extends munit.FunSuite {
  import DomainTestData._

  test("BSON conversion writes metadata dates and preserves ordinary source date strings") {
    val input = Obj("added_at" -> now.toString, "observed_at" -> now.toString, "deadline" -> "2026-12-14", "nested" -> Obj("processed_at" -> now.toString), "items" -> ujson.Arr(1, true, Null))
    val doc = MongoRepository.toDocument(input)
    assert(doc.get("added_at").isInstanceOf[Date])
    assert(doc.get("observed_at").isInstanceOf[Date])
    assert(doc.get("deadline").isInstanceOf[String])
    assertEquals(MongoRepository.fromDocument(doc), input)
  }

  private def withRepository(body: MongoRepository => Unit): Unit = {
    assume(sys.env.get("SM_TEST_SERVICES").contains("1"), "Set SM_TEST_SERVICES=1 to run real MongoDB tests")
    val name = "scholarshipmap_" + UUID.randomUUID().toString.replace("-", "") + "_scala_test"
    val repo = new MongoRepository(Settings.load().copy(mongoDatabase = name))
    try { repo.ensureIndexes(); body(repo) }
    finally { assert(repo.db.getName == name && name.endsWith("_scala_test")); repo.db.drop(); repo.close() }
  }

  test("a Spark batch stores each cross-source pair once without changing MinHash or source identities") { withRepository { repo =>
    val first = award
    val second = award
    second("id") = "finder-b"
    second("source_id") = "finder"
    second("cycle") = Null
    val future = award
    future("id") = "finder-c"
    future("source_id") = "finder"
    future("cycle") = "2028"
    future("deadline") = "2027-12-14"
    Seq(first, second, future).foreach { item =>
      repo.db.getCollection("scholarships").insertOne(MongoRepository.toDocument(Domain.scholarship(item)).append("_id", item("id").str))
    }
    val before = repo.records().sortBy(_("id").str)
    val run = Batch.run(Settings.load().copy(mongoDatabase = repo.db.getName))("snapshot_run_id").str
    val latest = repo.insights().get
    assertEquals(latest("near_duplicate_pairs").num, 3.0)
    val review = latest("cross_source_review")
    assertEquals(review("pairs").num, 1.0)
    assertEquals(review("scope").str, "full_snapshot")
    val example = review("examples")(0)
    assertEquals(example("left_id").str -> example("right_id").str, "award-a-2027" -> "finder-b")
    assertEquals(example("reason").str, "official_url")
    assertEquals(example("cycle").str, "unknown")
    val collection = repo.db.getCollection("cross_source_candidates")
    assertEquals(collection.countDocuments(new Document("run_id", run)), 1L)
    assertEquals(collection.find().first().getString("action"), "candidate_only_no_automatic_merge")
    assertEquals(repo.records().sortBy(_("id").str), before)
  }}

  test("real Mongo duplicates, stale events and audit-marker retry preserve data") { withRepository { repo =>
    val event = Events.make(Domain.scholarship(award), now)
    assertEquals(repo.applyEvent(event), "applied")
    val added = repo.get(award("id").str).get("added_at")
    assertEquals(repo.applyEvent(event), "duplicate")
    val newerRecord = award; newerRecord("title") = "New deadline announcement"
    val newer = Events.make(Domain.scholarship(newerRecord), now.plusSeconds(60), "updated")
    assertEquals(repo.applyEvent(newer), "applied")
    repo.db.getCollection("ingest_events").deleteOne(new Document("_id", event("event_id").str))
    assertEquals(repo.applyEvent(event), "stale")
    assertEquals(repo.get(award("id").str).get("title").str, "New deadline announcement")
    assertEquals(repo.get(award("id").str).get("added_at"), added)
    assertEquals(repo.records().size, 1)
    assertEquals(repo.db.getCollection("ingest_events").countDocuments(), 2L)
    assert(repo.db.getCollection("scholarships").find().first().get("added_at").isInstanceOf[Date])
  }}

  test("real Mongo preserves earlier cycles and ignores client storage metadata") { withRepository { repo =>
    val input = award; input("added_at") = "1900-01-01T00:00:00Z"
    repo.applyEvent(Events.make(Domain.scholarship(input), now, mode = "import"))
    val original = repo.get(input("id").str).get
    assertNotEquals(original("added_at"), Str("1900-01-01T00:00:00Z"))
    assertEquals(original("first_streamed_at"), Null)
    val next = award; next("cycle") = "2028"; next("title") = "Next cohort award"
    repo.applyEvent(Events.make(Domain.scholarship(next), now.plusSeconds(86400), "updated"))
    assertEquals(repo.records().map(_("cycle").str).toSet, Set("2027", "2028"))
    assertEquals(repo.get(input("id").str).get("title"), input("title"))
    intercept[IllegalArgumentException](repo.applyEvent(Events.make(Domain.scholarship(award), now, mode = "replay")))
  }}

  test("real Mongo same-time event ordering uses event ID and first live time survives retries") { withRepository { repo =>
    val first = Events.make(Domain.scholarship(award), now, mode = "import")
    repo.applyEvent(first)
    val added = repo.get(award("id").str).get("added_at")
    val changed = award; changed("title") = "A live update"
    val a = Events.make(Domain.scholarship(award), now.plusSeconds(60))
    val b = Events.make(Domain.scholarship(changed), now.plusSeconds(60), "updated")
    val sorted = Seq(a, b).sortBy(_("event_id").str)
    assertEquals(repo.applyEvent(sorted.last), "applied")
    assertEquals(repo.applyEvent(sorted.head), "stale")
    val result = repo.get(award("id").str).get
    assertEquals(result("title"), sorted.last("scholarship")("title"))
    assertEquals(result("added_at"), added)
    assertNotEquals(result("first_streamed_at"), Null)
    val firstStreamed = result("first_streamed_at")
    repo.applyEvent(sorted.last)
    assertEquals(repo.get(award("id").str).get("first_streamed_at"), firstStreamed)
  }}

  test("real Mongo data is durable before the audit marker, so failed audit writes remain retryable") { withRepository { repo =>
    val event = Events.make(Domain.scholarship(award), now)
    repo.db.runCommand(new Document("collMod", "ingest_events").append("validator", new Document("required_marker", new Document("$exists", true))))
    intercept[com.mongodb.MongoWriteException](repo.applyEvent(event))
    assertEquals(repo.get(award("id").str).get("title"), award("title"))
    assertEquals(repo.db.getCollection("source_records").countDocuments(), 1L)
    assertEquals(repo.db.getCollection("ingest_events").countDocuments(), 0L)
    repo.db.runCommand(new Document("collMod", "ingest_events").append("validator", new Document()))
    assertEquals(repo.applyEvent(event), "stale")
    assertEquals(repo.db.getCollection("ingest_events").countDocuments(), 1L)
  }}

  test("real Mongo backfills only actual audit history and exposes status contracts") { withRepository { repo =>
    val input = Domain.scholarship(award)
    val stored = MongoRepository.toDocument(input); stored.put("_id", input("id").str)
    repo.db.getCollection("scholarships").insertOne(stored)
    assertEquals(repo.backfillTimestamps(), 0)
    val processed = Date.from(now.plusSeconds(300))
    repo.db.getCollection("ingest_events").insertOne(new Document("_id", "audit-event").append("scholarship_id", input("id").str).append("processed_at", processed).append("observed_at", Date.from(now)).append("mode", "live").append("applied", true))
    assertEquals(repo.backfillTimestamps(), 1)
    assertEquals(repo.get(input("id").str).get("added_at").str, now.plusSeconds(300).toString)
    repo.saveSourceRun("official", Obj("status" -> "complete", "last_finished_at" -> now.toString))
    assertEquals(repo.sourceStatus().head("source_id"), Str("official"))
    assertEquals(repo.collectionSchedule(), Null)
    assertEquals(repo.insights(), None)
    assertEquals(repo.insightRecords(Obj(), "missing"), Seq.empty)
    repo.recordInvalid("x" * 11000, "bad" * 500, Some(5L))
    assertEquals(repo.streamStatus()("invalid_events").num, 1.0)
    assertEquals(repo.streamStatus()("processed_events").num, 1.0)
    assertEquals(repo.recentEvents().head("event_id"), Str("audit-event"))
    assertEquals(repo.db.getCollection("invalid_events").find().first().getString("raw").length, 10000)
  }}

  test("real Mongo activity pages keep ties ordered and exclude imports and new head events") { withRepository { repo =>
    val events = repo.db.getCollection("ingest_events")
    def stored(id: String, offset: Long, mode: String): Unit = {
      events.insertOne(new Document("_id", id).append("scholarship_id", "award")
        .append("title", "Award").append("processed_at", Date.from(now.plusSeconds(offset))).append("mode", mode))
    }
    stored("live-b", 20, "live")
    stored("live-a", 20, "live")
    stored("older", 10, "replay")
    stored("seed", 30, "import")
    assertEquals(repo.recentEvents(1).map(_("event_id").str), Seq("live-b"))

    stored("new-head", 40, "live")
    val first = MongoRepository.ActivityCursor(now.plusSeconds(20), "live-b")
    assertEquals(repo.recentEvents(2, Some(first)).map(_("event_id").str), Seq("live-a", "older"))
    val end = MongoRepository.ActivityCursor(now.plusSeconds(10), "older")
    assertEquals(repo.recentEvents(2, Some(end)), Seq.empty)
  }}
}
