package scholarshipmap.collectors

import java.net.{URI, URLEncoder}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, StandardCopyOption}
import java.text.Normalizer
import java.time.{Duration, Instant}
import java.util.Locale
import scala.collection.mutable
import scala.util.Try
import scala.util.control.NonFatal
import scholarshipmap.Domain
import ujson.{Arr, Null, Obj, Str, Value}
import Json._

object LocationEnricher {
  val RorApi = "https://api.ror.org/v2/organizations"
  private val institutionWords = "(?iu)universit|universidad|universidade|institut|istituto|college|academy|academie|école|school|library|bibliothek|centre|center".r
  private val unspecifiedHost = "(?iu)not (?:individually )?(?:named|specified)|institutions? (?:selected|not specified)|eligible (?:administering|swiss)|suitable academic host|universities (?:in|and|funded)|state.recognized university|accredited (?:four.year|colleges)|a university in|a french host|french higher education|eight SENSS|multiple (?:universities|higher)|participating (?:dutch|master)|relevant centres|piedmont universities|u\\.s\\. institutions|a consortium of|several leading european|the TCCM consortium".r
  def normalize(input: String): String = Normalizer.normalize(input.trim.replaceAll("(?i)^the\\s+", "").replace('ł', 'l').replace('Ł', 'L').replace('ø', 'o').replace('Ø', 'O'), Normalizer.Form.NFKD).replaceAll("\\p{M}", "").replaceAll("[^\\p{L}\\p{N}_]", "").toLowerCase(Locale.ROOT)
  def splitHosts(input: String): Seq[String] = {
    var text = input.replaceAll("\\([^)]*\\)", "").replaceAll("(?i)^.*?(?:coordinated by|partner universities:|including)\\s+", "")
    val comma = "(?u)(?<![\\p{L}\\p{N}_])([^;,]+),\\s*(University of [^;,]+)".r
    text = comma.replaceAllIn(text, m => java.util.regex.Matcher.quoteReplacement(if (institutionWords.findFirstIn(m.group(1)).nonEmpty) m.matched else m.group(1) + " " + m.group(2)))
    text.split("(?u);|,|\\s+(?:and|or|&)\\s+(?=(?:(?:the|a)\\s+)?(?:[\\p{L}\\p{N}_’'-]+\\s+){0,4}(?:University|Universit[\\p{L}\\p{N}_]*|Institute|College|Library|Academy|School)\\b)").toSeq.map { part =>
      part.replaceAll("^[ .–—]+|[ .–—]+$", "").replaceAll("(?i)^(?:and|or|the)\\s+", "").split("(?i)\\s+(?:for the first|for a second|is the degree|and thesis|and an eligible|and partner|depending on|for the return)", 2).head.trim
    }.filter(part => part.nonEmpty && part.head.isUpper && (institutionWords.findFirstIn(part).nonEmpty || "\\b[A-Z]{2,}\\b".r.findFirstIn(part).nonEmpty) && unspecifiedHost.findFirstIn(part).isEmpty)
  }
  private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(25)).followRedirects(HttpClient.Redirect.NEVER).build()
  def requestJson(url: String): Value = {
    val target = URI.create(url)
    require(target.getScheme == "https" && target.getHost == "api.ror.org" && target.getUserInfo == null, "ROR endpoint is not allowlisted")
    val response = http.send(HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(25)).header("User-Agent", PublicClient.UserAgent).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
    val body = response.body(); val bytes = try body.readNBytes(12000001) finally body.close()
    require(response.statusCode() == 200, s"ROR HTTP ${response.statusCode()}"); require(bytes.length <= 12000000, "ROR response exceeds the size limit")
    ujson.read(new String(bytes, StandardCharsets.UTF_8))
  }
  def readJson(path: Path, default: Value = Obj()): Value = if (Files.exists(path)) ujson.read(Files.readString(path, StandardCharsets.UTF_8)) else default
}

/** Exact ROR names only, complete result pages, reviewed aliases and explicit city constraints. */
final class LocationEnricher(val root: Path, val allowNetwork: Boolean = true, val maxRequests: Int = 300, fetchJson: String => Value = LocationEnricher.requestJson) {
  import LocationEnricher._
  require(maxRequests >= 0, "ROR request budget must not be negative")
  val cachePath: Path = root.resolve(".runtime/scala-collectors/ror-institutions-v2.json")
  val cache: Obj = Obj.from(readJson(if (Files.exists(cachePath)) cachePath else root.resolve(".runtime/ror-institutions-v2.json")).obj)
  private val references = readJson(root.resolve("data/institution-locations.json"))
  private val legacyHosts = readJson(root.resolve("data/host-institutions.json"))
  private val geography = readJson(root.resolve("data/countries.json"), Obj("countries" -> Obj()))
  private val locationDispositionKinds = Set("non_university_research_site", "non_university_fellowship", "field_research_across_countries", "student_selected_partner", "variable_clinical_placement", "temporary_college_venue", "online_no_physical_location", "online_with_periodic_residency")
  var requests = 0; var cacheHits = 0
  val failures = mutable.ArrayBuffer.empty[Obj]
  private def reviewedRecord(record: Obj): Option[Obj] = references.obj.get("records").flatMap(_.obj.get(str(record, "id"))).collect { case values: Obj => values }.filter { values =>
    values.obj.get("match").exists(m => m.obj.nonEmpty && m.obj.forall { case (k, value) => record.obj.get(k).contains(value) })
  }
  private def reviewedLocationDisposition(record: Obj): Option[Obj] = reviewedRecord(record).flatMap(_.obj.get("location_decision")).filter { decision =>
    locationDispositionKinds(str(decision, "kind")) && str(decision, "evidence_url").startsWith("https://") && str(decision, "note").nonEmpty
  }.map(value => Obj.from(value.obj))
  private def saveCache(): Unit = {
    Files.createDirectories(cachePath.getParent)
    val temp = Files.createTempFile(cachePath.getParent, "ror-institutions-", ".tmp")
    try { Files.writeString(temp, ujson.write(cache), StandardCharsets.UTF_8); try Files.move(temp, cachePath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) catch { case _: java.nio.file.AtomicMoveNotSupportedException => Files.move(temp, cachePath, StandardCopyOption.REPLACE_EXISTING) } }
    finally Files.deleteIfExists(temp)
  }
  private def count(entry: Value): Int = entry("number_of_results").num.toInt
  def query(name: String, rorId: Option[String] = None): (Option[Value], Option[String]) = {
    if (rorId.exists(id => !id.matches("https://ror\\.org/[a-z0-9]{9}"))) return (None, Some("invalid_reviewed_ror_id"))
    val identifier = rorId.map(_.split("/").last); val key = identifier.map("id:" + _).getOrElse(normalize(name))
    var entry = cache.obj.get(key)
    entry.foreach { value => cacheHits += 1; if (count(value) <= arr(value, "items").size) return (entry, None) }
    if (!allowNetwork) return (entry, Some(if (entry.nonEmpty) "incomplete_search_cache_only" else "cache_miss"))
    val queryText = entry.map(v => str(v, "query", name)).getOrElse(name)
    val phrase = "\"" + queryText.replaceAll("([+\\-=!(){}\\[\\]^\"~*?:\\\\/<>|&])", "\\\\$1") + "\""
    while (true) {
      if (requests >= maxRequests) return (entry, Some(if (entry.nonEmpty) "incomplete_search_request_budget_exhausted" else "request_budget_exhausted"))
      val page = entry.map(v => v.obj.get("pages_fetched").map(_.num.toInt).getOrElse(1) + 1).getOrElse(1)
      if (page > 500) return (entry, Some("incomplete_search_api_page_limit"))
      val url = identifier.map(id => RorApi + "/" + id).getOrElse(RorApi + "?query=" + URLEncoder.encode(phrase, StandardCharsets.UTF_8) + (if (page > 1) "&page=" + page else ""))
      requests += 1
      try {
        var payload = fetchJson(url)
        if (rorId.nonEmpty) { require(str(payload, "id") == rorId.get, "ROR identity response does not match the reviewed identifier"); payload = Obj("items" -> Arr(payload), "number_of_results" -> 1) }
        require(!payload.obj.contains("errors") && payload.obj.get("items").exists(_.arrOpt.nonEmpty), "ROR response does not contain a valid result page")
        val items = arr(payload, "items")
        val rawTotal = payload.obj.get("number_of_results").orElse(payload.obj.get("metadata").flatMap(_.obj.get("number_of_results"))).getOrElse(ujson.Num(items.size))
        require(rawTotal.numOpt.exists(n => n >= 0 && n == n.toInt.toDouble) && items.forall(v => str(v, "id").nonEmpty), "ROR result count or organization identity is invalid")
        val total = rawTotal.num.toInt
        require(entry.forall(v => count(v) == total), "ROR result count changed while retrieving pages; retry after cache review")
        val combined = mutable.LinkedHashMap.empty[String, Value]
        entry.toSeq.flatMap(v => arr(v, "items")).foreach(org => combined(str(org, "id")) = org)
        val previousCount = combined.size; items.foreach(org => combined(str(org, "id")) = org)
        require(entry.isEmpty || combined.size > previousCount, "ROR pagination made no progress; result set remains incomplete")
        val previousUrls = entry.toSeq.flatMap(v => v.obj.get("page_urls").map(_.arr.toSeq).getOrElse(Seq(v("query_url"))))
        val updated = Obj("query" -> queryText, "query_url" -> entry.map(_("query_url")).getOrElse(Str(url)), "page_urls" -> Arr.from(previousUrls :+ Str(url)), "fetched_at" -> Instant.now().toString, "pages_fetched" -> page, "number_of_results" -> total, "items" -> Arr.from(combined.values))
        entry = Some(updated); cache(key) = updated; saveCache()
        if (total <= combined.size) return (entry, None)
      } catch { case NonFatal(error) => failures += Obj("name" -> name, "page" -> page, "error" -> Option(error.getMessage).getOrElse(error.toString).take(200)); return (entry, Some(if (entry.nonEmpty) "incomplete_search_request_failed" else "request_failed")) }
    }
    (entry, None)
  }
  def hosts(record: Obj): (Seq[Value], Option[String]) = {
    reviewedRecord(record).foreach { values =>
      values.obj.get("blocked_reason").filter(_ != Null).foreach(reason => return (Seq.empty, Some(reason.str)))
      if (str(values, "evidence_url").nonEmpty && values.obj.contains("hosts")) return (arr(values, "hosts").map { case Str(name) => Obj("name" -> name); case value => value }, None)
    }
    val provider = str(record, "provider")
    if ((provider + " " + str(record, "title")).toLowerCase(Locale.ROOT).contains("university of the people")) return (Seq.empty, Some("online_programme_no_physical_study_location"))
    if ("(?i)\\bcampus\\b".r.findFirstIn(provider).nonEmpty) return (Seq.empty, Some("programme_campus_requires_review"))
    unspecifiedHost.findFirstMatchIn(provider).foreach { matched => if (matched.start == 0 || splitHosts(provider).isEmpty) return (Seq.empty, Some("host_institutions_not_specified")) }
    val aliases = references.obj.getOrElse("aliases", Obj())
    var names = if (aliases.obj.contains(provider)) Seq(provider) else if (provider.trim.isEmpty) splitHosts(str(record, "title").split("(?i)\\s[–—]\\s|\\s(?:Scholarships?|Fellowships?|Full Funding|Excellence)\\b", 2).head) else splitHosts(provider)
    legacyHosts.obj.get(str(record, "id")).flatMap(_.strOpt).foreach(name => names = Seq(name))
    val resolved = names.map { name => aliases.obj.get(name).filter(a => str(a, "evidence_url").nonEmpty).map(a => Obj("name" -> a("name"), "mention" -> name, "evidence_url" -> a("evidence_url"))).getOrElse(Obj("name" -> name)) }
    (resolved.groupBy(v => str(v, "name")).values.map(_.head).toSeq.sortBy(v => names.indexOf(str(v, "mention", str(v, "name")))), None)
  }
  def enrich(record: Obj, useRor: Boolean = true): (Obj, Seq[Obj]) = {
    val places = mutable.ArrayBuffer.from(arr(record, "placements")); val originalCountries = arr(record, "countries").map(_.str); val countries = mutable.Set.from(originalCountries)
    val decisions = mutable.ArrayBuffer.empty[Obj]
    if (useRor) {
      reviewedLocationDisposition(record) match {
        case Some(classification) => decisions += Obj("status" -> Str("not_applicable"), "reason" -> classification("kind"), "mention" -> Str(Option(str(record, "provider")).filter(_.nonEmpty).getOrElse(str(record, "title"))), "evidence_url" -> classification("evidence_url"), "note" -> classification("note"))
        case None =>
          val (explicitHosts, blocked) = hosts(record)
          val blockedRorIds = explicitHosts.filter(host => str(host, "blocked_reason").nonEmpty).flatMap(_.obj.get("ror_id").filter(_ != Null).map(_.str)).toSet
          if (blockedRorIds.nonEmpty) places.filterInPlace(p => str(p, "precision") == "country" || !blockedRorIds.contains(str(p, "source_url")))
          blocked.foreach(reason => decisions += Obj("status" -> "unresolved", "reason" -> reason, "mention" -> str(record, "provider")))
          if (explicitHosts.isEmpty && blocked.isEmpty) decisions += Obj("status" -> "unresolved", "reason" -> "no_explicit_host_extracted", "mention" -> Str(Option(str(record, "provider")).filter(_.nonEmpty).getOrElse(str(record, "title"))))
          explicitHosts.foreach { host =>
            val name = str(host, "name"); val evidence = str(host, "evidence_url", str(record, "official_url", str(record, "source_url")))
            val decision = Obj("mention" -> str(host, "mention", name), "query" -> name, "evidence_url" -> evidence)
            if (str(host, "city").nonEmpty) decision("required_city") = host("city")
            val existing = places.filter(p => str(p, "precision") != "country" && normalize(str(p, "name")) == normalize(name))
            if (str(host, "blocked_reason").nonEmpty) { decision("status") = "unresolved"; decision("reason") = host("blocked_reason") }
            else if (existing.nonEmpty) { decision("status") = "existing"; decision("ror_ids") = Arr.from(existing.map(_("source_url"))) }
            else {
              val (entry, error) = query(name, host.obj.get("ror_id").filter(_ != Null).map(_.str))
              error match {
                case Some(reason) => decision("status") = "unresolved"; decision("reason") = reason
                case None =>
                  val value = entry.get; val organizations = arr(value, "items")
                  val exact = organizations.filter(org => str(org, "status", "active") == "active" && host.obj.get("ror_id").filter(_ != Null).forall(_ == org("id")) && arr(org, "names").exists(n => normalize(str(n, "value")) == normalize(name))).groupBy(org => str(org, "id")).values.map(_.head).toSeq
                  val matches = exact.filter(org => originalCountries.isEmpty || arr(org, "locations").exists(loc => loc.obj.get("geonames_details").exists(geo => originalCountries.contains(str(geo, "country_code")))))
                  val reason = if (count(value) > organizations.size) Some("incomplete_search_requires_review") else if (exact.isEmpty) Some("no_exact_ror_name_or_reviewed_alias") else if (matches.isEmpty) Some("destination_country_conflict") else if (matches.size != 1) Some("ambiguous_ror_identity") else None
                  reason match {
                    case Some(why) =>
                      decision("status") = "unresolved"; decision("reason") = why; decision("exact_ror_ids") = strings(exact.map(org => str(org, "id")))
                      decision("candidate_names") = Arr.from(organizations.take(3).flatMap(org => arr(org, "names")).filter(n => arr(n, "types").contains(Str("ror_display"))).map(_("value")))
                    case None =>
                      val org = matches.head; val added = mutable.ArrayBuffer.empty[String]
                      arr(org, "locations").foreach { loc => loc.obj.get("geonames_details").foreach { geo =>
                        val country = str(geo, "country_code"); val lat = geo.obj.get("lat").filter(_ != Null); val lon = geo.obj.get("lng").filter(_ != Null)
                        val cityMatches = str(host, "city").isEmpty || normalize(str(geo, "name")) == normalize(str(host, "city"))
                        if (country.nonEmpty && (originalCountries.isEmpty || originalCountries.contains(country)) && lat.nonEmpty && lon.nonEmpty && cityMatches) {
                          if (!places.exists(p => p("source_url") == org("id") && p("lat") == lat.get && p("lon") == lon.get)) {
                            places += Obj("id" -> str(org, "id").split("/").last, "name" -> name, "country" -> country, "lat" -> lat.get, "lon" -> lon.get, "precision" -> "city", "source_url" -> org("id"))
                          }
                          added += country; if (originalCountries.isEmpty) countries += country
                        }
                      } }
                      if (added.nonEmpty) { decision("status") = "resolved"; decision("ror_id") = org("id"); decision("countries") = strings(added) }
                      else { decision("status") = "unresolved"; decision("reason") = "no_compatible_city_coordinates" }
                  }
              }
            }
            decisions += decision
          }
      }
    }
    countries.toSeq.sorted.foreach { country =>
      geography("countries").obj.get(country).filter(_ => !places.exists(p => str(p, "country") == country)).foreach { geo => places += Obj("id" -> ("country-" + country), "name" -> geo("name"), "country" -> country, "lat" -> geo("lat"), "lon" -> geo("lon"), "precision" -> "country", "source_url" -> geography("source_url")) }
    }
    val result = copy(record); result("placements") = Arr.from(places); result("countries") = strings(countries.toSeq.sorted)
    (Domain.scholarship(result), decisions.toSeq)
  }
}
