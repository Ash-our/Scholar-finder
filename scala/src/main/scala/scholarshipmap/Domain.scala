package scholarshipmap

import java.net.URI
import java.time.{Instant, LocalDate, LocalDateTime, OffsetDateTime, ZoneId, ZoneOffset}
import java.time.format.DateTimeFormatter
import java.util.Locale
import scala.util.control.NonFatal
import ujson.{Arr, Bool, Null, Num, Obj, Str, Value}

/** Validated JSON contracts shared by the API, collectors and stream sinks. */
object Domain {
  val storageFields: Set[String] = Set("added_at", "updated_at", "first_streamed_at", "last_event_id", "last_observed_at", "ingestion_mode")
  private val degrees = Set("bachelor", "master", "phd", "postdoc", "research", "other")
  private val modes = Set("live", "import", "replay", "test")
  private val countries = Locale.getISOCountries.toSet
  private val timeFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss", Locale.ROOT)

  private def fail(message: String): Nothing = throw new IllegalArgumentException(message)
  private def boundary[A](name: String)(body: => A): A = try body catch {
    case error: IllegalArgumentException => throw error
    case NonFatal(error) => throw new IllegalArgumentException(s"Invalid $name: ${error.getMessage}", error)
  }
  private def objectValue(value: Value, name: String): Obj = value match {
    case obj: Obj => obj
    case _ => fail(s"$name must be an object")
  }
  private def rejectExtras(obj: Obj, allowed: Set[String]): Unit = {
    val extra = obj.obj.keySet.toSet -- allowed
    if (extra.nonEmpty) fail("Unknown fields: " + extra.toSeq.sorted.mkString(", "))
  }
  private def required(obj: Obj, key: String): Value = obj.obj.getOrElse(key, fail(s"Missing $key"))
  private def string(value: Value, name: String, minimum: Int = 0, maximum: Int = Int.MaxValue): String = value match {
    case Str(text) =>
      val size = text.codePointCount(0, text.length)
      if (size < minimum || size > maximum) fail(s"$name length must be $minimum..$maximum")
      text
    case _ => fail(s"$name must be a string")
  }
  private def stringField(obj: Obj, key: String, default: Option[String] = None, minimum: Int = 0, maximum: Int = Int.MaxValue): Str =
    Str(string(obj.obj.getOrElse(key, default.map(Str(_)).getOrElse(fail(s"Missing $key"))), key, minimum, maximum))
  private def optionalString(obj: Obj, key: String): Value = obj.obj.getOrElse(key, Null) match {
    case Null => Null
    case value => Str(string(value, key))
  }
  private def enumField(obj: Obj, key: String, allowed: Set[String], default: Option[String] = None, optional: Boolean = false): Value = {
    val value = obj.obj.getOrElse(key, default.map(Str(_)).getOrElse(if (optional) Null else fail(s"Missing $key")))
    if (optional && value == Null) Null
    else {
      val text = string(value, key)
      if (!allowed(text)) fail(s"Invalid $key: $text")
      Str(text)
    }
  }
  private def array(value: Value, key: String): Seq[Value] = value match {
    case values: Arr => values.value.toSeq
    case _ => fail(s"$key must be an array")
  }
  private def strings(obj: Obj, key: String, transform: String => String = identity, maximum: Int = Int.MaxValue): Value = {
    val values = array(obj.obj.getOrElse(key, Arr()), key)
    if (values.size > maximum) fail(s"$key must have at most $maximum values")
    Arr.from(values.map(value => Str(transform(string(value, key)))))
  }
  private def country(text: String): String = {
    val code = text.toUpperCase(Locale.ROOT).trim
    if (!countries(code)) fail("رمز الدولة غير صالح")
    code
  }
  private def countryList(obj: Obj, key: String, wildcard: Boolean = false, maximum: Int = Int.MaxValue): Value = {
    val values = strings(obj, key, value => if (wildcard && value == "*") "*" else country(value), maximum)
    Arr.from(values.arr.map(_.str).distinct.sorted.map(Str(_)))
  }
  private def numeric(value: Value, key: String): Double = {
    val number = value match {
      case Num(n) => n
      case Str(text) => try text.trim.toDouble catch { case NonFatal(_) => fail(s"$key must be numeric") }
      case Bool(flag) => if (flag) 1.0 else 0.0
      case _ => fail(s"$key must be numeric")
    }
    if (!java.lang.Double.isFinite(number)) fail(s"$key must be finite")
    number
  }
  private def numberField(obj: Obj, key: String, minimum: Double, exclusiveMinimum: Boolean = false, maximum: Double = Double.MaxValue, default: Value = Null): Value = {
    obj.obj.getOrElse(key, default) match {
      case Null => Null
      case value =>
        val n = numeric(value, key)
        if ((if (exclusiveMinimum) n <= minimum else n < minimum) || n > maximum) fail(s"Invalid $key")
        Num(n)
    }
  }
  private def booleanField(obj: Obj, key: String, default: Boolean): Value = obj.obj.getOrElse(key, Bool(default)) match {
    case value: Bool => value
    case Num(0) => Bool(false)
    case Num(1) => Bool(true)
    case Str(text) if Set("0", "off", "f", "false", "n", "no")(text.toLowerCase(Locale.ROOT)) => Bool(false)
    case Str(text) if Set("1", "on", "t", "true", "y", "yes")(text.toLowerCase(Locale.ROOT)) => Bool(true)
    case _ => fail(s"$key must be boolean")
  }
  private def url(value: Value, key: String, optional: Boolean = false): Value = {
    if (optional && value == Null) return Null
    val text = string(value, key)
    boundary(key) {
      // The legacy contract validates scheme/host/credentials with urlsplit;
      // many real source paths contain quotes or spaces and must stay intact.
      val separator = text.indexOf("://")
      if (separator < 0) fail("يلزم رابط ويب عام صالح")
      val authorityEnd = text.indexWhere(c => c == '/' || c == '?' || c == '#', separator + 3)
      val origin = if (authorityEnd < 0) text else text.take(authorityEnd)
      val parsed = new URI(origin)
      val authority = Option(parsed.getRawAuthority).getOrElse(fail("يلزم رابط ويب عام صالح"))
      if (!Set("http", "https")(Option(parsed.getScheme).getOrElse("").toLowerCase(Locale.ROOT)) || authority.isEmpty || authority.contains("@") || parsed.getHost == "")
        fail("يلزم رابط ويب عام صالح")
      // URI.getHost is null for valid internationalized domains; the authority
      // is still required to contain a host and never user credentials.
      if (authority.startsWith(":")) fail("يلزم رابط ويب عام صالح")
      Str(text)
    }
  }

  /** Python's datetime JSON spelling: UTC Z, otherwise retain the input offset. */
  private[scholarshipmap] def dateTimeText(value: OffsetDateTime, utcZ: Boolean = true): String = {
    val micros = value.getNano / 1000
    val fraction = if (micros == 0) "" else "." + f"$micros%06d"
    val offset = if (value.getOffset == ZoneOffset.UTC && !utcZ) "+00:00" else value.getOffset.toString
    value.format(timeFormat) + fraction + offset
  }
  private def aware(value: Value, key: String): Value = boundary(key) {
    val parsed = value match {
      case Str(text) => OffsetDateTime.parse(text.replace(' ', 'T'), DateTimeFormatter.ISO_OFFSET_DATE_TIME)
      case number: Num =>
        val epoch = numeric(number, key)
        val seconds = math.floor(epoch).toLong
        Instant.ofEpochSecond(seconds, math.round((epoch - seconds) * 1000000) * 1000).atOffset(ZoneOffset.UTC)
      case _ => fail(s"$key must be an aware ISO timestamp")
    }
    Str(dateTimeText(parsed))
  }
  private[scholarshipmap] def instant(value: Value): Instant = boundary("timestamp") {
    OffsetDateTime.parse(string(value, "timestamp"), DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant
  }
  private def dateTimeField(obj: Obj, key: String, default: Value = Null): Value = obj.obj.getOrElse(key, default) match {
    case Null => Null
    case value => aware(value, key)
  }
  private def optionalDate(obj: Obj, key: String): Value = {
    val value = optionalString(obj, key)
    if (value != Null && value.str.nonEmpty) boundary(key) {
      val text = value.str.replace(' ', 'T')
      if (text.matches("[0-9]{8}")) LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE)
      else if (text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}Z")) LocalDate.parse(text.dropRight(1))
      else if (text.length == 10) LocalDate.parse(text)
      else {
        try OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        catch { case NonFatal(_) => LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME) }
      }
    }
    value
  }
  private def placement(value: Value): Obj = {
    val obj = objectValue(value, "placement")
    // Legacy Placement ignores unknown fields; Scholarship and Profile forbid them.
    Obj("id" -> stringField(obj, "id"), "name" -> stringField(obj, "name"), "country" -> Str(country(string(required(obj, "country"), "country"))),
      "lat" -> Num(numeric(required(obj, "lat"), "lat")), "lon" -> Num(numeric(required(obj, "lon"), "lon")),
      "precision" -> enumField(obj, "precision", Set("campus", "city", "country")), "source_url" -> url(required(obj, "source_url"), "source_url")) match {
      case result if result("lat").num.abs <= 90 && result("lon").num.abs <= 180 => result
      case _ => fail("Invalid placement coordinates")
    }
  }

  def scholarship(value: Value): Obj = boundary("scholarship") {
    val obj = objectValue(value, "scholarship")
    val result = Obj(
      "id" -> stringField(obj, "id", minimum = 1, maximum = 150), "source_id" -> stringField(obj, "source_id", minimum = 1, maximum = 60),
      "source_record_id" -> stringField(obj, "source_record_id", minimum = 1, maximum = 150), "title" -> stringField(obj, "title", minimum = 1, maximum = 700),
      "title_ar" -> optionalString(obj, "title_ar"), "provider" -> stringField(obj, "provider", Some("")),
      "source_url" -> url(required(obj, "source_url"), "source_url"), "official_url" -> url(obj.obj.getOrElse("official_url", Null), "official_url", optional = true),
      "cycle" -> optionalString(obj, "cycle"), "countries" -> countryList(obj, "countries"), "degrees" -> strings(obj, "degrees", value => { if (!degrees(value)) fail(s"Invalid degree: $value"); value }),
      "fields" -> strings(obj, "fields"), "funding" -> enumField(obj, "funding", Set("full", "partial", "tuition", "stipend", "unknown"), Some("unknown")),
      "description" -> stringField(obj, "description", Some("")), "eligibility_text" -> stringField(obj, "eligibility_text", Some("")),
      "nationalities" -> countryList(obj, "nationalities", wildcard = true), "excluded_nationalities" -> countryList(obj, "excluded_nationalities"),
      "minimum_gpa" -> numberField(obj, "minimum_gpa", 0), "gpa_scale" -> numberField(obj, "gpa_scale", 0, exclusiveMinimum = true),
      "extra_requirements" -> strings(obj, "extra_requirements"), "deadline" -> optionalDate(obj, "deadline"), "deadline_text" -> stringField(obj, "deadline_text", Some("")),
      "deadline_timezone" -> optionalString(obj, "deadline_timezone"), "deadline_confidence" -> enumField(obj, "deadline_confidence", Set("confirmed", "estimated", "recurring", "unknown"), Some("unknown")),
      "opens_at" -> optionalDate(obj, "opens_at"), "reported_status" -> enumField(obj, "reported_status", Set("open", "upcoming", "closed", "unknown"), Some("unknown")),
      "open_evidence" -> enumField(obj, "open_evidence", Set("accepting_applications", "date_window", "rolling"), optional = true),
      "official_verified_at" -> dateTimeField(obj, "official_verified_at"), "verification_note" -> stringField(obj, "verification_note", Some("")),
      "fetched_at" -> dateTimeField(obj, "fetched_at", Str(Instant.now.toString)), "source_checked_at" -> dateTimeField(obj, "source_checked_at"),
      "placements" -> Arr.from(array(obj.obj.getOrElse("placements", Arr()), "placements").map(placement)), "identity_resolved" -> booleanField(obj, "identity_resolved", default = false),
      "added_at" -> dateTimeField(obj, "added_at"), "updated_at" -> dateTimeField(obj, "updated_at"), "first_streamed_at" -> dateTimeField(obj, "first_streamed_at"),
      "last_event_id" -> optionalString(obj, "last_event_id"), "last_observed_at" -> dateTimeField(obj, "last_observed_at"), "ingestion_mode" -> enumField(obj, "ingestion_mode", modes, optional = true))
    rejectExtras(obj, result.obj.keySet.toSet)
    if (obj.obj.get("fetched_at").contains(Null)) fail("fetched_at cannot be null")
    if (result("minimum_gpa") != Null && (result("gpa_scale") == Null || result("minimum_gpa").num > result("gpa_scale").num)) fail("حد المعدل يحتاج مقياسًا صالحًا")
    if (result("deadline_timezone") != Null) boundary("deadline_timezone") {
      val zone = result("deadline_timezone").str
      if (!ZoneId.getAvailableZoneIds.contains(zone)) fail("المنطقة الزمنية غير صالحة")
      ZoneId.of(zone)
    }
    result
  }

  def profile(value: Value): Obj = boundary("profile") {
    val obj = objectValue(value, "profile")
    val result = Obj("nationality" -> Str(country(string(required(obj, "nationality"), "nationality"))), "gpa" -> numberField(obj, "gpa", 0),
      "gpa_scale" -> numberField(obj, "gpa_scale", 0, exclusiveMinimum = true, maximum = 1000, default = Num(100)),
      "field" -> stringField(obj, "field", minimum = 1, maximum = 100), "degree" -> enumField(obj, "degree", degrees),
      "preferred_countries" -> countryList(obj, "preferred_countries", maximum = 30))
    rejectExtras(obj, result.obj.keySet.toSet)
    if (result("gpa_scale") == Null) fail("gpa_scale cannot be null")
    if (result("gpa") != Null && result("gpa").num > result("gpa_scale").num) fail("المعدل لا يمكن أن يتجاوز مقياسه")
    result
  }

  def event(value: Value): Obj = boundary("event") {
    val obj = objectValue(value, "event")
    val record = scholarship(required(obj, "scholarship"))
    if (obj.obj.getOrElse("schema_version", Num(1)) != Num(1)) fail("Unsupported event schema_version")
    val result = Obj("schema_version" -> Num(1), "event_id" -> stringField(obj, "event_id", minimum = 16, maximum = 128),
      "source_id" -> stringField(obj, "source_id"), "source_record_id" -> stringField(obj, "source_record_id"),
      "event_type" -> enumField(obj, "event_type", Set("discovered", "updated", "closed")), "observed_at" -> aware(required(obj, "observed_at"), "observed_at"),
      "content_hash" -> stringField(obj, "content_hash"), "mode" -> enumField(obj, "mode", modes, Some("live")), "run_id" -> optionalString(obj, "run_id"), "scholarship" -> record)
    rejectExtras(obj, result.obj.keySet.toSet)
    if (result("source_id") != record("source_id") || result("source_record_id") != record("source_record_id")) fail("Event source does not match scholarship source")
    result
  }
}
