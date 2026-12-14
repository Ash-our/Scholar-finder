package scholarshipmap

import java.time.Instant
import java.util.Locale
import scala.collection.mutable
import scholarshipmap.Api.{Filters, Repository, instant, iso, text}
import scholarshipmap.ApiRequests.inBounds
import ujson.{Arr, Obj, Value}

private[scholarshipmap] final class CatalogueApi(repo: Repository, clock: () => Instant) {
  private def strings(record: Obj, key: String): Seq[String] = record.obj.get(key).map(_.arr.toSeq.map(_.str)).getOrElse(Seq.empty)
  private def identity(record: Obj): Boolean = record.obj.get("identity_resolved").exists(_.bool)
  private def places(record: Obj): Seq[Obj] = record.obj.get("placements").map(_.arr.toSeq.map(_.asInstanceOf[Obj])).getOrElse(Seq.empty)

  private def selected(filters: Filters, now: Instant, snapshot: Option[String] = None): Seq[Obj] = {
    val query = Obj()
    Seq(("countries", filters.country.toUpperCase(Locale.ROOT)), ("degrees", filters.degree), ("fields", filters.field), ("funding", filters.funding))
      .filter(_._2.nonEmpty).foreach { case (key, value) => query(key) = value }
    if (filters.q.nonEmpty) query("$or") = Arr.from(Seq("title", "title_ar", "provider").map(key => Obj(key -> Obj("$regex" -> java.util.regex.Pattern.quote(filters.q), "$options" -> "i"))))
    if (filters.placement.nonEmpty) query("placements.id") = filters.placement
    val rows = snapshot.map(repo.insightRecords(query, _)).getOrElse(repo.records(query))
    rows.filter { record =>
      val state = Catalog.applicationState(record, now)
      (filters.country.isEmpty || strings(record, "countries").contains(filters.country.toUpperCase(Locale.ROOT))) &&
      (filters.degree.isEmpty || strings(record, "degrees").contains(filters.degree)) &&
      (filters.field.isEmpty || strings(record, "fields").contains(filters.field)) &&
      (filters.funding.isEmpty || text(record, "funding") == filters.funding) &&
      (filters.placement.isEmpty || places(record).exists(p => text(p, "id") == filters.placement)) &&
      (filters.bbox.isEmpty || places(record).exists(inBounds(_, filters.bbox))) &&
      s"${text(record, "title")} ${text(record, "title_ar")} ${text(record, "provider")}".toLowerCase(Locale.ROOT).contains(filters.q.toLowerCase(Locale.ROOT)) &&
      (if (filters.status == "discover") state != "closed" else filters.status == "all" || filters.status == state)
    }
  }

  def response(filters: Filters, profile: Option[Obj]): Obj = {
    val now = clock()
    var records = selected(filters, now)
    val matches = profile.map(p => records.map(r => text(r, "id") -> Matching.recommend(r, p)).toMap).getOrElse(Map.empty[String, Obj])
    if (profile.nonEmpty) records = records.filter(r => matches(text(r, "id"))("compatible").bool)
    val statusOrder = Map("open" -> 0, "upcoming" -> 1, "unverified" -> 2, "closed" -> 3)
    records = filters.sort match {
      case "newest" => records.sortWith((a, b) => instant(text(a, "fetched_at")).isAfter(instant(text(b, "fetched_at"))))
      case "added" => records.sortWith((a, b) => {
        val left = Option(text(a, "added_at")).filter(_.nonEmpty).map(instant).getOrElse(Instant.MIN)
        val right = Option(text(b, "added_at")).filter(_.nonEmpty).map(instant).getOrElse(Instant.MIN)
        left.isAfter(right)
      })
      case "title" => records.sortBy(r => Option(text(r, "title_ar")).filter(_.nonEmpty).getOrElse(text(r, "title")))
      case _ => records.sortWith { (a, b) =>
        val order = statusOrder(Catalog.applicationState(a, now)).compare(statusOrder(Catalog.applicationState(b, now)))
        val dateOrder = Catalog.deadlineSortKey(a).compareTo(Catalog.deadlineSortKey(b))
        if (order != 0) order < 0 else if (dateOrder != 0) dateOrder < 0 else text(a, "title") < text(b, "title")
      }
    }
    if (profile.nonEmpty) records = records.sortBy(r => -matches(text(r, "id"))("score").num)
    val items = records.slice(filters.offset, filters.offset + filters.limit).map { record =>
      val result = Catalog.publicRecord(record, now)
      if (profile.nonEmpty) result("match") = matches(text(record, "id"))
      result
    }
    val mapped = records.map { record =>
      val result = Obj.from(record.obj.toSeq)
      result("countries") = Arr.from(strings(record, "countries").filter(c => filters.country.isEmpty || c == filters.country.toUpperCase(Locale.ROOT)))
      result("placements") = Arr.from(places(record).filter(p => inBounds(p, filters.bbox) && (filters.country.isEmpty || text(p, "country") == filters.country.toUpperCase(Locale.ROOT))))
      result
    }
    val statuses = records.groupBy(Catalog.applicationState(_, now)).map { case (key, rows) => key -> ujson.Num(rows.size) }
    val lastFetched: Value = records.sortWith((a, b) => instant(text(a, "fetched_at")).isAfter(instant(text(b, "fetched_at")))).headOption.map(_("fetched_at")).getOrElse(ujson.Null)
    Obj("items" -> Arr.from(items), "total" -> records.size, "offset" -> filters.offset, "limit" -> filters.limit,
      "status_counts" -> Obj.from(statuses), "confirmed_count" -> records.count(identity), "unverified_listing_count" -> records.count(r => !identity(r)),
      "map" -> Catalog.mapGroups(mapped, now), "generated_at" -> iso(now), "last_fetched_at" -> lastFetched)
  }

  def insights(filters: Filters, profile: Option[Obj]): Obj = {
    val snapshot = repo.insights().filter(r => text(r, "snapshot_run_id").nonEmpty)
    if (snapshot.isEmpty) return Obj("ready" -> false, "data" -> ujson.Null)
    val now = clock()
    val records = selected(filters, now, Some(text(snapshot.get, "snapshot_run_id"))).filter(r => profile.forall(p => Matching.recommend(r, p)("compatible").bool))
    def dimensions(attribute: String, label: String): Arr = {
      val counts = mutable.Map.empty[String, Int]
      records.foreach { r =>
        val values = if (attribute == "funding") Seq(text(r, attribute)) else strings(r, attribute).distinct
        values.foreach(v => counts(v) = counts.getOrElse(v, 0) + 1)
      }
      Arr.from(counts.toSeq.sortBy { case (key, count) => (-count, key) }.map { case (key, count) => Obj(label -> key, "opportunities" -> count) })
    }
    val statuses = records.groupBy(Catalog.applicationState(_, now)).toSeq.sortBy(_._1).map { case (key, rows) => Obj("status" -> key, "listings" -> rows.size) }
    val deadlines = records.filter(r => text(r, "deadline").nonEmpty && Catalog.applicationState(r, now) == "open")
      .sortWith((a, b) => Catalog.deadlineSortKey(a).isBefore(Catalog.deadlineSortKey(b))).take(12)
      .map(r => Obj("id" -> r("id"), "title" -> ujson.Str(Option(text(r, "title_ar")).filter(_.nonEmpty).getOrElse(text(r, "title"))), "deadline" -> r("deadline")))
    val result = Obj.from(snapshot.get.obj.toSeq)
    result("total_listings") = records.size
    result("confirmed_opportunities") = records.count(identity)
    result("by_country") = dimensions("countries", "country")
    result("by_degree") = dimensions("degrees", "degree")
    result("by_funding") = dimensions("funding", "funding")
    result("by_status") = Arr.from(statuses)
    result("upcoming_deadlines") = Arr.from(deadlines)
    result("scope") = "current_filters_and_profile_over_materialized_spark_snapshot"
    Obj("ready" -> true, "data" -> result)
  }
}
