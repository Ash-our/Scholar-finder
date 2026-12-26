package scholarshipmap

import com.sun.net.httpserver.HttpExchange
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import java.util.{Base64, Locale}
import scala.util.control.NonFatal
import scholarshipmap.Api.{Failure, Filters, instant}
import scholarshipmap.MongoRepository.ActivityCursor
import ujson.Obj

private[scholarshipmap] object ApiRequests {
  private val maxBodyBytes = 65536

  def query(exchange: HttpExchange): Map[String, String] = {
    val raw = Option(exchange.getRequestURI.getRawQuery).getOrElse("")
    if (raw.length > 8192) throw Failure(414, "رابط الطلب أطول من الحد المسموح")
    val parts = if (raw.isEmpty) Seq.empty else raw.split("&", -1).toSeq
    if (parts.size > 64) throw Failure(422, "عدد المرشحات يتجاوز الحد المسموح")
    try parts.map { part =>
      val pair = part.split("=", 2)
      URLDecoder.decode(pair(0), UTF_8) -> URLDecoder.decode(if (pair.length == 2) pair(1) else "", UTF_8)
    }.toMap catch { case _: IllegalArgumentException => throw Failure(422, "ترميز المرشحات غير صالح") }
  }

  def jsonBody(exchange: HttpExchange): ujson.Value = {
    val media = Option(exchange.getRequestHeaders.getFirst("Content-Type")).getOrElse("").takeWhile(_ != ';').trim.toLowerCase(Locale.ROOT)
    if (media.nonEmpty && media != "application/json" && !(media.startsWith("application/") && media.endsWith("+json"))) throw Failure(415, "يلزم إرسال البيانات بصيغة JSON")
    Option(exchange.getRequestHeaders.getFirst("Content-Length")).foreach { value =>
      val length = try value.toLong catch { case _: NumberFormatException => throw Failure(400, "حجم الطلب غير صالح") }
      if (length > maxBodyBytes) throw Failure(413, "بيانات الطلب أكبر من الحد المسموح")
    }
    val input = exchange.getRequestBody
    val bytes = input.readNBytes(maxBodyBytes + 1)
    if (bytes.length > maxBodyBytes) throw Failure(413, "بيانات الطلب أكبر من الحد المسموح")
    val decoded = try UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString
    catch { case _: java.nio.charset.CharacterCodingException => throw Failure(422, "ترميز بيانات JSON غير صالح") }
    var depth = 0
    var quoted = false
    var escaped = false
    decoded.foreach { char =>
      if (quoted) {
        if (escaped) escaped = false
        else if (char == '\\') escaped = true
        else if (char == '"') quoted = false
      } else if (char == '"') quoted = true
      else if (char == '{' || char == '[') {
        depth += 1
        if (depth > 64) throw Failure(422, "بيانات JSON متداخلة أكثر من الحد المسموح")
      } else if (char == '}' || char == ']') depth -= 1
    }
    try ujson.read(decoded) catch { case NonFatal(_) => throw Failure(422, "بيانات JSON غير صالحة") }
  }

  def profile(exchange: HttpExchange): Obj = {
    val value = jsonBody(exchange)
    try Domain.profile(value) catch {
      case error: IllegalArgumentException =>
        val message = Option(error.getMessage).filter(_.exists(c => c >= '\u0600' && c <= '\u06ff')).getOrElse("بيانات الملف الشخصي غير صالحة")
        throw Failure(422, message)
    }
  }

  def parseFilters(query: Map[String, String]): Filters = {
    def bounded(key: String, max: Int, default: String = ""): String = {
      val value = query.getOrElse(key, default)
      if (value.codePointCount(0, value.length) > max) throw Failure(422, s"قيمة المرشح $key أطول من الحد المسموح")
      value
    }
    def integer(key: String, default: Int, min: Int, max: Int): Int = {
      val value = try query.get(key).map(_.toInt).getOrElse(default) catch { case _: NumberFormatException => throw Failure(422, "قيمة التصفح غير صالحة") }
      if (value < min || value > max) throw Failure(422, "قيمة التصفح خارج النطاق المسموح")
      value
    }
    val status = bounded("status", 20, "discover")
    if (!Set("discover", "open", "upcoming", "closed", "unverified", "all")(status)) throw Failure(422, "حالة التقديم غير صالحة")
    val sort = bounded("sort", 20, "deadline")
    if (!Set("deadline", "newest", "added", "title")(sort)) throw Failure(422, "ترتيب النتائج غير صالح")
    val bbox = bounded("bbox", 150)
    if (bbox.nonEmpty) bounds(bbox)
    Filters(bounded("q", 120), bounded("country", 2), bounded("degree", 30), bounded("field", 100), bounded("funding", 30),
      bounded("placement", 150), bbox, status, sort, integer("offset", 0, 0, 1000000), integer("limit", 30, 1, 100))
  }

  private def bounds(value: String): Seq[Double] = {
    val parsed = try value.split(",", -1).toSeq.map(_.toDouble) catch { case _: NumberFormatException => throw Failure(422, "حدود الخريطة غير صالحة") }
    if (parsed.size != 4 || !parsed.forall(java.lang.Double.isFinite)) throw Failure(422, "حدود الخريطة غير صالحة")
    val Seq(west, south, east, north) = parsed: @unchecked
    if (west < -180 || west > 180 || east < -180 || east > 180 || south < -90 || north > 90 || south > north)
      throw Failure(422, "حدود الخريطة غير صالحة")
    parsed
  }
  def inBounds(place: Obj, bbox: String): Boolean = {
    if (bbox.isEmpty) true
    else {
      val Seq(west, south, east, north) = bounds(bbox): @unchecked
      val lat = place("lat").num
      val lon = place("lon").num
      south <= lat && lat <= north && (if (west <= east) west <= lon && lon <= east else lon >= west || lon <= east)
    }
  }

  def readActivityCursor(token: String): ActivityCursor = {
    def invalid = Failure(422, "مؤشر صفحة الأحداث غير صالح")
    if (token.length > 1024 || !token.matches("[A-Za-z0-9_-]+")) throw invalid
    val decoded = try UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getUrlDecoder.decode(token))).toString
    catch { case NonFatal(_) => throw invalid }
    val parts = decoded.split(":", 2)
    if (parts.length != 2 || parts(1).isEmpty || parts(1).codePointCount(0, parts(1).length) > 128) throw invalid
    val milliseconds = parts(0).toLongOption.getOrElse(throw invalid)
    ActivityCursor(Instant.ofEpochMilli(milliseconds), parts(1))
  }

  def activityCursor(event: Obj): String = {
    val processedAt = instant(event("processed_at").str).toEpochMilli
    Base64.getUrlEncoder.withoutPadding().encodeToString(s"$processedAt:${event("event_id").str}".getBytes(UTF_8))
  }
}
