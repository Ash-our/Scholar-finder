package scholarshipmap

import com.mongodb.{ErrorCategory, MongoWriteException}
import com.mongodb.client.model.UpdateOptions
import java.time.Instant
import org.bson.Document
import scala.jdk.CollectionConverters._
import scala.util.Using
import ujson.{Arr, Obj, Value}

/** Local human decisions belong to a particular pair of calls, never to a Spark run or a live listing. */
private[scholarshipmap] object DuplicateReviews {
  private val fields = Seq("id", "source_id", "title", "provider", "source_url", "official_url",
    "cycle", "degrees", "deadline", "deadline_text", "deadline_timezone")
  private val transitions = Map(
    "pending" -> Set("approved", "distinct", "deferred"),
    "deferred" -> Set("pending", "approved", "distinct"),
    "approved" -> Set("pending"), "distinct" -> Set("pending"))
  private def conflict(): Nothing =
    throw Api.Failure(409, "تغيّرت بيانات الإعلانين أو قرار المراجعة. حدّث القائمة قبل المتابعة.")
  private def invalid(): Nothing =
    throw Api.Failure(422, "تحقّق من القرار وأدخل سببًا من 1 إلى 500 حرف.")

  private def evidence(record: Obj): Obj = Obj.from(fields.map { name =>
    name -> (if (name == "degrees") Arr.from(record(name).arr.sortBy(_.str)) else record(name))
  })
  private def key(left: Value, right: Value): String = SparkRuntime.sha256(Arr(left, right).render())

  final case class Approval(left: String, right: String, reviewId: String) {
    def matches(a: Obj, b: Obj): Boolean = key(evidence(a), evidence(b)) == reviewId
  }

  // Public evidence only. Reusing the review key makes cycle and deadline changes invalidate a link.
  lazy val published: Seq[Approval] = Using.resource(getClass.getResourceAsStream("/approved-duplicates.json")) { stream =>
    ujson.read(stream.readAllBytes()).arr.toSeq.map { pair =>
      val left = evidence(pair("left").asInstanceOf[Obj])
      val right = evidence(pair("right").asInstanceOf[Obj])
      Approval(left("id").str, right("id").str, key(left, right))
    }
  }

  def approvals(repo: MongoRepository): Seq[Approval] = {
    val projection = new Document("left_id", 1).append("right_id", 1).append("status", 1)
    val decisions = Using.resource(repo.db.getCollection("duplicate_reviews").find().projection(projection).iterator()) { rows =>
      rows.asScala.map(row => row.getString("_id") -> row).toMap
    }
    // A local reopen or rejection supersedes the published decision for that exact evidence.
    published.filterNot(p => decisions.contains(p.reviewId)) ++ decisions.iterator.collect {
      case (id, row) if row.getString("status") == "approved" =>
        Approval(row.getString("left_id"), row.getString("right_id"), id)
    }
  }

  private def documents(repo: MongoRepository, name: String, filter: Document): Vector[Obj] =
    Using.resource(repo.db.getCollection(name).find(filter).iterator()) { cursor =>
      cursor.asScala.map(MongoRepository.fromDocument).toVector
    }

  def queue(repo: MongoRepository): Obj = {
    val run = repo.insights().flatMap(_.obj.get("snapshot_run_id")).flatMap(_.strOpt)
      .getOrElse(return Obj("items" -> Arr()))
    val pairs = documents(repo, "cross_source_candidates", new Document("run_id", run))
    val ids = pairs.flatMap(p => Seq(p("left_id").str, p("right_id").str)).distinct
    val filter = Obj("_id" -> Obj("$in" -> Arr.from(ids.map(id => s"$run:$id"))))
    val rows = repo.insightRecords(filter, run).map(r => r("id").str -> evidence(r)).toMap
    val cases = pairs.map { pair =>
      val left = rows.getOrElse(pair("left_id").str, conflict())
      val right = rows.getOrElse(pair("right_id").str, conflict())
      val question = ReviewPriorities.question(left("id").str, right("id").str)
      Obj("question" -> question.map(ujson.Str(_)).getOrElse(ujson.Null: Value),
        "review_id" -> key(left, right), "left" -> left, "right" -> right,
        "reason" -> pair("reason"), "deadline" -> pair("deadline"), "cycle" -> pair("cycle"))
    }
    val keys = cases.map(_("review_id").str)
    val decisions = documents(repo, "duplicate_reviews", new Document("_id", new Document("$in", keys.asJava)))
      .map(row => row("_id").str -> row).toMap
    cases.foreach { item =>
      val saved = decisions.get(item("review_id").str)
      item("version") = saved.map(_("version")).getOrElse(ujson.Num(0))
      item("status") = saved.map(_("status")).getOrElse(ujson.Str("pending"))
      item("history") = saved.map(_("history")).getOrElse(Arr())
    }
    val ordered = cases.sortBy(ReviewPriorities.order)
    Obj("run_id" -> run, "items" -> Arr.from(ordered))
  }

  def save(repo: MongoRepository, input: Value, at: Instant): Unit = {
    if (!input.objOpt.exists(_.keySet == Set("review_id", "version", "status", "note"))) invalid()
    val id = input("review_id").strOpt.filter(_.matches("[a-f0-9]{64}")).getOrElse(invalid())
    val version = input("version").numOpt.filter(n => n >= 0 && n.isValidInt).map(_.toInt).getOrElse(invalid())
    val status = input("status").strOpt.filter(transitions.contains).getOrElse(invalid())
    val note = input("note").strOpt.map(_.strip()).filter(s => s.nonEmpty && s.codePointCount(0, s.length) <= 500).getOrElse(invalid())
    val snapshot = queue(repo)
    val item = snapshot("items").arr.find(_("review_id").str == id).getOrElse(conflict())
    if (version != item("version").num || !transitions(item("status").str)(status)) conflict()
    // Collectors can change the live details before the next batch publishes.
    def live(side: String) = evidence(repo.get(item(side)("id").str).getOrElse(conflict()))
    if (key(live("left"), live("right")) != id) conflict()

    val event = Obj("status" -> status, "note" -> note, "decided_at" -> at.toString, "run_id" -> snapshot("run_id"))
    val update = Obj("$setOnInsert" -> Obj("left_id" -> item("left")("id"), "right_id" -> item("right")("id")),
      "$set" -> Obj("status" -> status), "$inc" -> Obj("version" -> 1), "$push" -> Obj("history" -> event))
    // A second writer cannot overwrite a decision, including two simultaneous first submissions.
    try {
      val result = repo.db.getCollection("duplicate_reviews").updateOne(
        new Document("_id", id).append("version", Int.box(version)), MongoRepository.toDocument(update),
        new UpdateOptions().upsert(version == 0))
      if (result.getModifiedCount == 0 && result.getUpsertedId == null) conflict()
    } catch {
      case e: MongoWriteException if e.getError.getCategory == ErrorCategory.DUPLICATE_KEY => conflict()
    }
  }
}
