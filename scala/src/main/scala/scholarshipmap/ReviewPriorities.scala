package scholarshipmap

import scala.util.Using
import ujson.Obj

/** Review prompts are editorial hints. Only the latest Spark run can supply candidates. */
private[scholarshipmap] object ReviewPriorities {
  private val prompts = Using.resource(getClass.getResourceAsStream("/duplicate-priorities.json")) { stream =>
    ujson.read(stream.readAllBytes()).arr.map { row =>
      (row("left").str, row("right").str) -> row("question").str
    }.toMap
  }

  def question(left: String, right: String): Option[String] = prompts.get(left -> right)

  def order(item: Obj): (Boolean, Boolean, Boolean, String, String) =
    (item("status").str != "pending", item("question") == ujson.Null,
      item("deadline").str != "different_days", item("left")("id").str, item("right")("id").str)
}
