package scholarshipmap

import java.time.{Instant, LocalDate, LocalDateTime, LocalTime, OffsetDateTime, ZoneId, ZoneOffset}
import scala.collection.mutable
import ujson.{Arr, Obj, Value}

/** Time-sensitive projections. These never change the stored source provenance. */
object Catalog {
  private def string(record: Obj, key: String): Option[String] = record.obj.get(key).filter(_ != ujson.Null).map(_.str).filter(_.nonEmpty)
  private def values(record: Obj, key: String): Seq[Value] = record.obj.get(key).map(_.arr.toSeq).getOrElse(Seq.empty)
  private def confirmed(record: Obj): Boolean = record.obj.get("identity_resolved").exists(_.bool)
  private def zone(record: Obj): ZoneId = ZoneId.of(string(record, "deadline_timezone").getOrElse("UTC"))
  private def timestamp(value: String, zoneId: ZoneId): Instant = {
    val normalized = value.replace(' ', 'T')
    // Legacy fromisoformat accepts these two source spellings as midnight.
    // Only the ordinary ten-character date has the full-day semantics below.
    if (normalized.matches("[0-9]{8}")) return LocalDate.parse(normalized, java.time.format.DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(zoneId).toInstant
    if (normalized.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}Z")) return LocalDate.parse(normalized.dropRight(1)).atStartOfDay(zoneId).toInstant
    try OffsetDateTime.parse(normalized).toInstant
    catch { case _: java.time.format.DateTimeParseException => LocalDateTime.parse(normalized).atZone(zoneId).toInstant }
  }

  private[scholarshipmap] def deadlineInstant(value: String, timezone: Option[String]): Instant = {
    val zoneId = ZoneId.of(timezone.filter(_.nonEmpty).getOrElse("UTC"))
    if (value.length == 10) LocalDate.parse(value).atTime(LocalTime.of(23, 59, 59, 999999000)).atZone(zoneId).toInstant
    else timestamp(value, zoneId)
  }

  def deadlineSortKey(record: Obj): Instant =
    string(record, "deadline").map(deadlineInstant(_, string(record, "deadline_timezone"))).getOrElse(Instant.MAX)

  def applicationState(record: Obj, now: Instant): String = {
    if (string(record, "reported_status").contains("closed")) return "closed"
    val localToday = now.atZone(zone(record)).toLocalDate
    val deadline = string(record, "deadline")
    if (string(record, "deadline_confidence").contains("confirmed") && deadline.exists { value =>
      if (value.length == 10) LocalDate.parse(value).isBefore(localToday) else timestamp(value, zone(record)).isBefore(now)
    }) return "closed"
    val opening = string(record, "opens_at")
    if (opening.exists { value =>
      if (value.length == 10) LocalDate.parse(value).isAfter(localToday) else timestamp(value, zone(record)).isAfter(now)
    }) return "upcoming"
    val verified = string(record, "official_verified_at").map(timestamp(_, ZoneOffset.UTC))
    if (verified.isEmpty || verified.exists(_.isAfter(now.plusSeconds(300))) || verified.exists(_.isBefore(now.minusSeconds(7 * 86400))) ||
        string(record, "official_url").isEmpty || !confirmed(record)) return "unverified"
    if (string(record, "reported_status").contains("upcoming")) return "upcoming"
    val evidence = string(record, "open_evidence")
    if (string(record, "reported_status").contains("open") && evidence.exists(Set("accepting_applications", "rolling"))) return "open"
    if (evidence.contains("date_window") && opening.nonEmpty && deadline.nonEmpty && string(record, "deadline_confidence").contains("confirmed")) return "open"
    "unverified"
  }

  def publicRecord(record: Obj, now: Instant): Obj = {
    val result = Obj.from(record.obj.toSeq)
    result("application_state") = applicationState(record, now)
    result
  }

  def mapGroups(records: Seq[Obj], now: Instant, country: String = ""): Obj = {
    case class CountryRow(ids: mutable.Set[String] = mutable.Set.empty, confirmed: mutable.Set[String] = mutable.Set.empty,
                          universities: mutable.Set[String] = mutable.Set.empty, unlocated: mutable.Set[String] = mutable.Set.empty)
    val countries = mutable.Map.empty[String, CountryRow]
    val groups = mutable.LinkedHashMap.empty[String, Obj]
    val confirmedIds = mutable.Set.empty[String]
    var placementCount = 0
    var unmappedCount = 0
    records.foreach { record =>
      val id = record("id").str
      val isConfirmed = confirmed(record)
      if (isConfirmed) confirmedIds += id
      val places = values(record, "placements").map(_.obj).filter(p => country.isEmpty || p("country").str == country.toUpperCase(java.util.Locale.ROOT))
      placementCount += places.size
      if (places.isEmpty) unmappedCount += 1
      values(record, "countries").map(_.str).filter(c => country.isEmpty || c == country.toUpperCase(java.util.Locale.ROOT)).foreach { code =>
        val row = countries.getOrElseUpdate(code, CountryRow())
        row.ids += id
        if (isConfirmed) row.confirmed += id
        val locations = places.filter(p => p("country").str == code && Set("city", "campus")(p("precision").str)).map(_("id").str)
        row.universities ++= locations
        if (locations.isEmpty) row.unlocated += id
      }
      places.foreach { place =>
        val key = s"${place("country").str}:${place("id").str}"
        val group = groups.getOrElseUpdate(key, {
          val row = Obj.from(place.toSeq)
          row("key") = key
          row("scholarship_ids") = Arr()
          row("confirmed_scholarship_ids") = Arr()
          row("confirmed_count") = 0
          row("unverified_count") = 0
          row
        })
        if (!group("scholarship_ids").arr.exists(_.str == id)) {
          group("scholarship_ids").arr += ujson.Str(id)
          val counter = if (isConfirmed) "confirmed_count" else "unverified_count"
          group(counter) = group(counter).num.toInt + 1
          if (isConfirmed) group("confirmed_scholarship_ids").arr += ujson.Str(id)
        }
      }
    }
    Obj("countries" -> Arr.from(countries.toSeq.sortBy(_._1).map { case (code, row) =>
      Obj("country" -> code, "listing_count" -> row.ids.size, "confirmed_count" -> row.confirmed.size,
        "university_count" -> row.universities.size, "unlocated_count" -> row.unlocated.size)
    }), "groups" -> Arr.from(groups.values), "opportunity_count" -> confirmedIds.size,
      "unverified_listing_count" -> (records.size - confirmedIds.size), "placement_count" -> placementCount, "unmapped_count" -> unmappedCount)
  }
}
