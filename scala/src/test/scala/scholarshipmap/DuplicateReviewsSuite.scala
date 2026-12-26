package scholarshipmap

import java.time.Instant
import java.util.UUID
import org.bson.Document
import ujson.{Arr, Obj, Value}

class DuplicateReviewsSuite extends munit.FunSuite {
  private val now = Instant.parse("2026-12-26T19:00:00Z")
  private def withRepo(body: MongoRepository => Unit): Unit = {
    assume(sys.env.get("SM_TEST_SERVICES").contains("1"))
    val name = "reviews_" + UUID.randomUUID().toString.replace("-", "") + "_scala_test"
    val repo = new MongoRepository(Settings.load().copy(mongoDatabase = name))
    try {
      repo.ensureIndexes()
      Seq("a", "b").foreach { id =>
        val listing = DomainTestData.award
        listing("id") = id
        listing("source_id") = if (id == "a") "finder" else "scholarpal"
        if (id == "b") listing("cycle") = ujson.Null
        repo.db.getCollection("scholarships").insertOne(MongoRepository.toDocument(Domain.scholarship(listing)).append("_id", id))
      }
      snapshot(repo, "first")
      body(repo)
    } finally {
      assertEquals(repo.db.getName, name)
      repo.db.drop()
      repo.close()
    }
  }

  private def snapshot(repo: MongoRepository, run: String): Unit = {
    val uri = Settings.load().mongoUri
    val database = repo.db.getName
    repo.records().foreach { record =>
      val id = record("id").str
      repo.db.getCollection("insight_catalogue").insertOne(MongoRepository.toDocument(record)
        .append("_id", s"$run:$id").append("_snapshot_run_id", run))
    }
    MongoInsights.saveCrossSource(Iterator(CrossSource.Pair("a", "b", "finder", "scholarpal",
      "official_url", "unknown", "same_day", "Engineering", "Engineering")), uri, database, run)
    repo.db.getCollection("insights").updateOne(new Document("_id", "latest"),
      new Document("$set", new Document("snapshot_run_id", run)), new com.mongodb.client.model.UpdateOptions().upsert(true))
  }

  private def current(repo: MongoRepository): Value = DuplicateReviews.queue(repo)("items")(0)
  private def decision(row: Value, status: String, note: String = "Reviewed both application rounds"): Obj =
    Obj("review_id" -> row("review_id"), "version" -> row("version"), "status" -> status, "note" -> note)
  private def failWith(status: Int)(run: => Any): Unit = assertEquals(intercept[Api.Failure](run).status, status)

  test("an approval survives a new batch and reopening preserves history and original rows") { withRepo { repo =>
    val catalogue = new CatalogueApi(new Api.MongoApi(repo), () => now)
    def total = catalogue.response(Api.Filters(status = "all"), None)("total").num.toInt
    assertEquals(total, 2)
    val original = repo.records().sortBy(_("id").str)
    val item = current(repo)
    assertEquals(item("status").str, "pending")
    assertEquals(item("left")("cycle").str, "2027")
    assertEquals(item("right")("cycle"), ujson.Null)
    DuplicateReviews.save(repo, decision(item, "approved", "  Same intake  "), now)
    snapshot(repo, "second")
    val approved = current(repo)
    assertEquals(total, 1)
    val detail = catalogue.detail("b").get
    assertEquals(detail("related_listings")(0)("id").str, "a")
    assert(!detail.render().contains("Same intake"))
    assertEquals(approved("status").str, "approved")
    assertEquals(approved("history")(0)("note").str, "Same intake")
    assertEquals(approved("history")(0)("decided_at").str, now.toString)
    failWith(409)(DuplicateReviews.save(repo, decision(item, "distinct"), now))
    failWith(409)(DuplicateReviews.save(repo, decision(approved, "distinct"), now))
    DuplicateReviews.save(repo, decision(approved, "pending"), now.plusSeconds(1))
    assertEquals(total, 2)
    DuplicateReviews.save(repo, decision(current(repo), "deferred"), now.plusSeconds(2))
    assertEquals(total, 2)
    DuplicateReviews.save(repo, decision(current(repo), "distinct"), now.plusSeconds(3))
    assertEquals(total, 2)
    val after = current(repo)
    assertEquals(after("version").num, 4.0)
    assertEquals(after("history").arr.map(_("status").str).toList, List("approved", "pending", "deferred", "distinct"))
    assertEquals(repo.records().sortBy(_("id").str), original)
    assertEquals(repo.db.getCollection("cross_source_candidates").countDocuments(), 2L)
  }}

  test("changed evidence rejects an old screen and does not inherit a prior decision") { withRepo { repo =>
    DuplicateReviews.save(repo, decision(current(repo), "approved"), now)
    val saved = current(repo)
    repo.db.getCollection("scholarships").updateOne(new Document("_id", "a"),
      new Document("$set", new Document("cycle", "2028")))
    failWith(409)(DuplicateReviews.save(repo, decision(saved, "pending"), now))
    snapshot(repo, "next")
    assertNotEquals(current(repo)("review_id"), saved("review_id"))
    assertEquals(current(repo)("status").str, "pending")
    assertEquals(current(repo)("history"), Arr())
    failWith(409)(DuplicateReviews.save(repo, decision(saved, "pending"), now))
    assertEquals(repo.db.getCollection("duplicate_reviews").countDocuments(), 1L)
  }}

  test("two reviewers submitting the same version can record only one decision") { withRepo { repo =>
    import scala.concurrent.{Await, Future}
    import scala.concurrent.ExecutionContext.Implicits.global
    import scala.concurrent.duration._
    val row = current(repo)
    val results = Seq("approved", "distinct").map { status =>
      Future {
        try { DuplicateReviews.save(repo, decision(row, status), now); 200 }
        catch { case failure: Api.Failure => failure.status }
      }
    }
    assertEquals(Await.result(Future.sequence(results), 20.seconds).sorted, Seq(200, 409))
    assertEquals(current(repo)("history").arr.size, 1)
  }}

  test("reject invalid decisions, missing reasons and unrelated pairs") { withRepo { repo =>
    val row = current(repo)
    val input = decision(row, "approved")
    for ((field, bad) <- Seq[(String, Value)]("status" -> "maybe", "note" -> "   ", "note" -> ("x" * 501),
        "version" -> 0.5, "version" -> -1, "review_id" -> Obj(), "run_id" -> "fake")) {
      val invalid = Obj.from(input.obj)
      invalid(field) = bad
      failWith(422)(DuplicateReviews.save(repo, invalid, now))
    }
    input("review_id") = "a" * 64
    failWith(409)(DuplicateReviews.save(repo, input, now))
    assertEquals(repo.db.getCollection("duplicate_reviews").countDocuments(), 0L)
  }}
}
