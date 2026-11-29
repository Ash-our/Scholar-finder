package scholarshipmap

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.{Instant, ZoneOffset}
import ujson.{Arr, Bool, Null, Num, Obj, Str, Value}

object Events {
  private[scholarshipmap] def sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)).map(b => f"${b & 0xff}%02x").mkString

  // json.dumps uses spaces, unescaped Unicode/slashes and Python's float repr.
  // Every numeric scholarship field is a float after the domain boundary.
  private def floatText(number: Double): String = {
    if (number == 0.0) return if (java.lang.Double.doubleToRawLongBits(number) < 0) "-0.0" else "0.0"
    val raw = java.lang.Double.toString(number).toLowerCase(java.util.Locale.ROOT)
    val exponent = math.floor(math.log10(math.abs(number))).toInt
    if (exponent < -4 || exponent >= 16) {
      val parts = raw.split("e")
      val (mantissa, power) = if (parts.length == 2) (parts(0).stripSuffix(".0"), parts(1).toInt)
      else {
        val decimal = new java.math.BigDecimal(raw).stripTrailingZeros
        val unscaled = decimal.unscaledValue.toString
        val sign = if (unscaled.startsWith("-")) "-" else ""
        val digits = unscaled.stripPrefix("-")
        (sign + digits.head + (if (digits.length > 1) "." + digits.tail else ""), digits.length - decimal.scale - 1)
      }
      mantissa + "e" + (if (power < 0) "-" else "+") + f"${math.abs(power)}%02d"
    } else {
      val decimal = new java.math.BigDecimal(raw).toPlainString
      if (decimal.contains(".")) decimal else decimal + ".0"
    }
  }
  private def quote(text: String): String = {
    val out = new StringBuilder("\"")
    text.foreach {
      case '"' => out.append("\\\"")
      case '\\' => out.append("\\\\")
      case '\b' => out.append("\\b")
      case '\f' => out.append("\\f")
      case '\n' => out.append("\\n")
      case '\r' => out.append("\\r")
      case '\t' => out.append("\\t")
      case c if c < ' ' => out.append(f"\\u${c.toInt}%04x")
      case c => out.append(c)
    }
    out.append('"').toString
  }
  private def canonical(value: Value): String = value match {
    case obj: Obj => obj.obj.toSeq.sortBy(_._1).map { case (key, item) => quote(key) + ": " + canonical(item) }.mkString("{", ", ", "}")
    case arr: Arr => arr.value.map(canonical).mkString("[", ", ", "]")
    case Str(text) => quote(text)
    case Num(number) => floatText(number)
    case Bool(value) => if (value) "true" else "false"
    case Null => "null"
  }

  def contentHash(record: Obj): String = {
    val normalized = Domain.scholarship(record)
    sha256(canonical(Obj.from(normalized.obj.filterNot { case (key, _) => key == "fetched_at" || Domain.storageFields(key) })))
  }

  def make(record: Obj, observedAt: Instant, eventType: String = "discovered", mode: String = "live", runId: Option[String] = None): Obj = {
    val normalized = Domain.scholarship(record)
    val digest = contentHash(normalized)
    val identityTime = Domain.dateTimeText(observedAt.atOffset(ZoneOffset.UTC), utcZ = false)
    val identity = s"${normalized("source_id").str}:${normalized("source_record_id").str}:$digest:$identityTime:${runId.getOrElse("")}"
    Domain.event(Obj("schema_version" -> 1, "event_id" -> sha256(identity), "source_id" -> normalized("source_id"),
      "source_record_id" -> normalized("source_record_id"), "event_type" -> eventType, "observed_at" -> observedAt.toString,
      "content_hash" -> digest, "mode" -> mode, "run_id" -> runId.map(Str(_)).getOrElse(Null), "scholarship" -> normalized))
  }
}
