package scholarshipmap

import java.nio.file.{Files, Path}
import ujson.{Obj, Str}

class ReviewPrioritiesSuite extends munit.FunSuite {
  test("start with precisely the six uncertain candidates, including both conflicting deadlines") {
    val report = ujson.read(Files.readString(Path.of("benchmarks/results/scala-cross-source-543-2026-12-26.json")))
    val cases = report("review_pairs").arr.map { pair =>
      val left = pair("left").str
      val right = pair("right").str
      val question = ReviewPriorities.question(left, right)
      assertEquals(question.nonEmpty, pair("label").str == "uncertain")
      Obj("left" -> Obj("id" -> left), "right" -> Obj("id" -> right), "deadline" -> pair("deadline"),
        "status" -> "pending", "question" -> question.map(Str(_)).getOrElse(ujson.Null: ujson.Value))
    }.toVector
    val sorted = cases.reverse.sortBy(ReviewPriorities.order)
    assertEquals(sorted.take(6).map(_("question").str).distinct.size, 6)
    assert(sorted.drop(6).forall(_("question") == ujson.Null))
    assertEquals(sorted.take(2).map(_("left")("id").str), Vector("finder-4063", "finder-6240"))
    sorted.head("status") = "approved"
    assertEquals(sorted.sortBy(ReviewPriorities.order).last("status").str, "approved")
    assertEquals(ReviewPriorities.question("finder-4063", "unrelated"), None)
  }
}
