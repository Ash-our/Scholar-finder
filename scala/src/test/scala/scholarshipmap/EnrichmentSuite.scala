package scholarshipmap

import java.net.{URI, URLDecoder}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scholarshipmap.collectors.{Json, LocationEnricher}
import scala.collection.mutable
import ujson.{Arr, Null, Obj, Str, Value}

class EnrichmentSuite extends munit.FunSuite {
  import Json._
  private def testRoot(): Path = {
    val root = Files.createTempDirectory("scala-enrichment-"); Files.createDirectories(root.resolve("data"))
    Files.writeString(root.resolve("data/countries.json"), """{"source_url":"https://example.org/geo","countries":{"DE":{"name":"Germany","lat":51,"lon":10},"GB":{"name":"United Kingdom","lat":55,"lon":-3},"US":{"name":"United States","lat":39,"lon":-98},"NL":{"name":"Netherlands","lat":52,"lon":5},"FR":{"name":"France","lat":47,"lon":2}}}""")
    root
  }
  private def record(provider: String = "Alpha University", countries: Seq[String] = Seq("DE"), title: String = "Alpha Masters"): Obj = Domain.scholarship(Obj("id" -> "test-award", "source_id" -> "test", "source_record_id" -> "award", "title" -> title, "provider" -> provider, "source_url" -> "https://example.org/award", "countries" -> strings(countries), "fetched_at" -> "2026-11-26T12:00:00Z"))
  private def organization(name: String, country: String = "DE", id: String = "01example", city: String = "Berlin", lat: Double = 52.5, lon: Double = 13.4): Obj = Obj("id" -> ("https://ror.org/" + id), "status" -> "active", "names" -> Arr(Obj("value" -> name, "types" -> Arr("ror_display"))), "locations" -> Arr(Obj("geonames_details" -> Obj("country_code" -> country, "name" -> city, "lat" -> lat, "lng" -> lon))))
  private def cities(record: Obj): Seq[Value] = arr(record, "placements").filter(p => str(p, "precision") != "country")
  private class Replies {
    val values = mutable.Map.empty[String, Seq[Value]]; val urls = mutable.ArrayBuffer.empty[String]
    def get(url: String): Value = {
      urls += url
      val uri = URI.create(url)
      val query = Option(uri.getRawQuery).map(q => URLDecoder.decode(q.split("&").head.stripPrefix("query="), StandardCharsets.UTF_8).stripPrefix("\"").stripSuffix("\"").replace("\\", "")).getOrElse(uri.getPath.split("/").last)
      val items = values.getOrElse(query, Seq.empty); Obj("items" -> Arr.from(items), "number_of_results" -> items.size)
    }
  }
  test("multiple explicit hosts retain existing country/city placements and resolve independently") {
    val root = testRoot(); val replies = new Replies; replies.values("Beta University") = Seq(organization("Beta University", "GB", "02example"))
    val original = record("Alpha University; Beta University", Seq("DE", "GB"))
    val first = Obj("id" -> "01example", "name" -> "Alpha University", "country" -> "DE", "lat" -> 52.5, "lon" -> 13.4, "precision" -> "city", "source_url" -> "https://ror.org/01example")
    val country = Obj("id" -> "country-GB", "name" -> "United Kingdom", "country" -> "GB", "lat" -> 55, "lon" -> -3, "precision" -> "country", "source_url" -> "https://example.org/geo")
    original("placements") = Arr(first, country)
    val (result, _) = new LocationEnricher(root, fetchJson = replies.get).enrich(original)
    assertEquals(cities(result).map(p => str(p, "name")).toSet, Set("Alpha University", "Beta University")); assert(arr(result, "placements").contains(country)); assertEquals(original("placements"), Arr(first, country))
  }
  test("empty source countries derive from explicit hosts and a repeated pass is idempotent") {
    val root = testRoot(); val replies = new Replies; replies.values("Alpha University") = Seq(organization("Alpha University")); replies.values("Beta University") = Seq(organization("Beta University", "GB", "02example"))
    val resolver = new LocationEnricher(root, fetchJson = replies.get); val original = record("Alpha University, Beta University", Seq.empty)
    val (first, _) = resolver.enrich(original); assertEquals(first("countries"), Arr("DE", "GB")); assertEquals(cities(first).size, 2)
    val (second, _) = resolver.enrich(first); assertEquals(second, first); assertEquals(replies.urls.size, 2)
    assert(Files.exists(root.resolve(".runtime/scala-collectors/ror-institutions-v2.json")))
  }
  test("and list splits hosts but preserves and inside institutional names") {
    assertEquals(LocationEnricher.splitHosts("Alpha University and Institute of Science and Technology"), Seq("Alpha University", "Institute of Science and Technology"))
    assertEquals(LocationEnricher.splitHosts("Royal Holloway, University of London"), Seq("Royal Holloway University of London"))
    assertEquals(LocationEnricher.normalize("The Łódź Universität"), "lodzuniversitat")
  }
  test("explicit title institution resolves only when provider is empty") {
    val root = testRoot(); val replies = new Replies; replies.values("Alpha University") = Seq(organization("Alpha University"))
    val resolver = new LocationEnricher(root, fetchJson = replies.get)
    assertEquals(cities(resolver.enrich(record("", title = "Alpha University – Excellence Scholarships"))._1).size, 1)
    assertEquals(cities(resolver.enrich(record("Foundation", title = "Alpha University – Excellence Scholarships"))._1).size, 0)
  }
  test("fuzzy, duplicate exact and destination conflicts retain country precision") {
    val variants = Seq(Seq(organization("Alpha University of Applied Sciences")), Seq(organization("Alpha University"), organization("Alpha University", id = "02example")), Seq(organization("Alpha University", "GB")))
    val expected = Seq("no_exact_ror_name_or_reviewed_alias", "ambiguous_ror_identity", "destination_country_conflict")
    variants.zip(expected).foreach { case (items, reason) =>
      val replies = new Replies; replies.values("Alpha University") = items
      val (result, decisions) = new LocationEnricher(testRoot(), fetchJson = replies.get).enrich(record())
      assertEquals(cities(result).size, 0); assertEquals(decisions.head("reason"), Str(reason)); assertEquals(arr(result, "placements").head("precision"), Str("country"))
    }
  }
  test("online programmes, generic providers and named campus block institution headquarters") {
    Seq("University of the People" -> "online_programme_no_physical_study_location", "A suitable academic host institution selected by the applicant" -> "host_institutions_not_specified", "Alpha University, Metropolitan campus" -> "programme_campus_requires_review").foreach { case (provider, reason) =>
      val replies = new Replies; val (result, decisions) = new LocationEnricher(testRoot(), fetchJson = replies.get).enrich(record(provider, Seq.empty))
      assertEquals(cities(result).size, 0); assertEquals(decisions.head("reason"), Str(reason)); assertEquals(replies.urls.size, 0)
    }
  }
  test("reviewed alias needs evidence and source country remains binding") {
    val root = testRoot(); Files.writeString(root.resolve("data/institution-locations.json"), """{"aliases":{"AUni":{"name":"Alpha University","evidence_url":"https://alpha.example/about"}}}""")
    val replies = new Replies; replies.values("Alpha University") = Seq(organization("Alpha University"))
    val resolver = new LocationEnricher(root, fetchJson = replies.get)
    assertEquals(cities(resolver.enrich(record("AUni"))._1).size, 1); assertEquals(cities(resolver.enrich(record("AUni", Seq("GB")))._1).size, 0)
  }
  test("reviewed source identity cannot leak and required city never substitutes another campus") {
    val root = testRoot(); val reviewed = Obj("records" -> Obj("test-award" -> Obj("match" -> Obj("provider" -> "Alpha University Amsterdam campus"), "evidence_url" -> "https://alpha.example/programme", "hosts" -> Arr(Obj("name" -> "Alpha University", "city" -> "Amsterdam")))))
    Files.writeString(root.resolve("data/institution-locations.json"), ujson.write(reviewed)); val replies = new Replies; replies.values("Alpha University") = Seq(organization("Alpha University"))
    val resolver = new LocationEnricher(root, fetchJson = replies.get); val (result, decisions) = resolver.enrich(record("Alpha University Amsterdam campus"))
    assertEquals(cities(result).size, 0); assertEquals(decisions.head("reason"), Str("no_compatible_city_coordinates")); assertEquals(decisions.head("required_city"), Str("Amsterdam"))
    assertEquals(cities(resolver.enrich(record("Foundation"))._1).size, 0)
  }
  test("reviewed blocked host retracts a matching stale ROR city in proposals without changing input") {
    val root = testRoot(); val original = record("Alpha University"); val stale = Obj("id" -> "01example", "name" -> "Alpha University", "country" -> "DE", "lat" -> 52.5, "lon" -> 13.4, "precision" -> "city", "source_url" -> "https://ror.org/01example")
    original("placements") = Arr(stale)
    val reviewed = Obj("records" -> Obj("test-award" -> Obj(
      "match" -> Obj("provider" -> "Alpha University", "title" -> "Alpha Masters"),
      "evidence_url" -> "https://alpha.example/programme",
      "hosts" -> Arr(Obj("name" -> "Alpha University", "ror_id" -> "https://ror.org/01example", "blocked_reason" -> "programme_campus_requires_review", "evidence_url" -> "https://alpha.example/programme")))))
    Files.writeString(root.resolve("data/institution-locations.json"), ujson.write(reviewed))
    val input = root.resolve("input.jsonl"); val originalLine = ujson.write(original); Files.writeString(input, originalLine + "\n")
    val output = root.resolve(".runtime/out")
    val report = Enrichment.propose(Settings(root = root), input.toString, output.toString, cacheOnly = true, maxRequests = 0)
    val proposal = Domain.scholarship(ujson.read(Files.readString(output.resolve("proposed.jsonl")).trim))
    assertEquals(cities(proposal).size, 0)
    assertEquals(report("records")(0)("removed_placements")(0)("source_url"), Str("https://ror.org/01example"))
    assertEquals(report("records")(0)("decisions")(0)("reason"), Str("programme_campus_requires_review"))
    assertEquals(report("api_requests"), ujson.Num(0)); assertEquals(Files.readString(input), originalLine + "\n")
  }
  test("reviewed non-university and online classifications skip ROR while a changed record loses the decision") {
    val root = testRoot()
    val reviewed = Obj("records" -> Obj("test-award" -> Obj(
      "match" -> Obj("provider" -> "Alpha University", "title" -> "Alpha Masters"),
      "location_decision" -> Obj("kind" -> "online_no_physical_location", "evidence_url" -> "https://alpha.example/online", "note" -> "This award is delivered online."))))
    Files.writeString(root.resolve("data/institution-locations.json"), ujson.write(reviewed))
    val replies = new Replies; replies.values("Alpha University") = Seq(organization("Alpha University")); val resolver = new LocationEnricher(root, fetchJson = replies.get)
    val (classified, decision) = resolver.enrich(record("Alpha University", Seq.empty))
    assertEquals(decision.head("status"), Str("not_applicable")); assertEquals(decision.head("reason"), Str("online_no_physical_location"))
    assertEquals(cities(classified).size, 0); assertEquals(replies.urls.size, 0)

    val changed = record("Alpha University", Seq.empty, "Alpha Masters II")
    val (resolved, changedDecision) = resolver.enrich(changed)
    assertEquals(changedDecision.head("status"), Str("resolved")); assertEquals(cities(resolved).size, 1); assertEquals(replies.urls.size, 1)
  }
  test("cache-only missing evidence never requests HTTP and failed requests do not poison cache") {
    val root = testRoot(); val replies = new Replies
    val (_, cacheAudit) = new LocationEnricher(root, allowNetwork = false, fetchJson = replies.get).enrich(record())
    assertEquals(cacheAudit.head("reason"), Str("cache_miss")); assertEquals(replies.urls.size, 0)
    val resolver = new LocationEnricher(root, fetchJson = _ => throw new java.io.IOException("temporary outage"))
    val (_, audit) = resolver.enrich(record()); assertEquals(audit.head("reason"), Str("request_failed")); assertEquals(resolver.failures.size, 1); assertEquals(resolver.cache.obj.size, 0)
  }
  test("later exact result requires complete pagination; request budget and cache resume remain explicit") {
    val root = testRoot(); val urls = mutable.ArrayBuffer.empty[String]
    def get(url: String): Value = {
      urls += url
      if (url.contains("page=2")) Obj("number_of_results" -> 21, "items" -> Arr(organization("Alpha University")))
      else Obj("number_of_results" -> 21, "items" -> Arr.from((1 to 20).map(i => organization("Other University " + i, id = "other" + i))))
    }
    val partial = new LocationEnricher(root, maxRequests = 1, fetchJson = get); val (first, audit) = partial.enrich(record())
    assertEquals(cities(first).size, 0); assertEquals(audit.head("reason"), Str("incomplete_search_request_budget_exhausted"))
    val (_, cacheAudit) = new LocationEnricher(root, allowNetwork = false, fetchJson = get).enrich(record()); assertEquals(cacheAudit.head("reason"), Str("incomplete_search_cache_only")); assertEquals(urls.size, 1)
    val resumed = new LocationEnricher(root, maxRequests = 1, fetchJson = get); val (last, _) = resumed.enrich(record("The Alpha University"))
    assertEquals(cities(last).size, 1); assertEquals(urls.size, 2); assert(urls.last.contains("page=2")); assert(URLDecoder.decode(urls.last, StandardCharsets.UTF_8).contains("\"Alpha University\""))
    assertEquals(resumed.cache("alphauniversity")("items").arr.size, 21)
  }
  test("pagination failures keep partial evidence and reject result count changes or no progress") {
    val root = testRoot()
    def failSecond(url: String): Value = if (url.contains("page=2")) throw new java.io.IOException("second page unavailable") else Obj("number_of_results" -> 2, "items" -> Arr(organization("Other University")))
    val resolver = new LocationEnricher(root, fetchJson = failSecond); val (result, decisions) = resolver.enrich(record())
    assertEquals(cities(result).size, 0); assertEquals(decisions.head("reason"), Str("incomplete_search_request_failed")); assertEquals(resolver.cache("alphauniversity")("items").arr.size, 1)
    val repeat = new LocationEnricher(root, fetchJson = _ => Obj("number_of_results" -> 2, "items" -> Arr(organization("Other University"))))
    assertEquals(repeat.enrich(record())._2.head("reason"), Str("incomplete_search_request_failed"))
  }
  test("reviewed American University identity validates ROR ID, exact name, country and city") {
    val root = testRoot(); Files.copy(Paths.get("data/institution-locations.json"), root.resolve("data/institution-locations.json"))
    val original = record("American University", Seq("US"), "American University Emerging Global Leader Scholarship"); original("id") = "scholars4dev-7085"; original("source_id") = "scholars4dev"; original("source_record_id") = "7085"
    val valid = organization("American University", "US", "052w4zt36", "Washington", 38.89511, -77.03637)
    val urls = mutable.ArrayBuffer.empty[String]; val resolver = new LocationEnricher(root, fetchJson = url => { urls += url; valid })
    val (result, _) = resolver.enrich(original); assertEquals(cities(result).map(_("id").str), Seq("052w4zt36")); assertEquals(urls.toSeq, Seq(LocationEnricher.RorApi + "/052w4zt36"))
    assertEquals(resolver.enrich(original)._1, result); assertEquals(urls.size, 1)
    Seq("name", "country", "city", "identifier").foreach { mismatch =>
      val alternateRoot = testRoot(); Files.copy(Paths.get("data/institution-locations.json"), alternateRoot.resolve("data/institution-locations.json"))
      val org = copy(valid)
      mismatch match { case "name" => org("names")(0)("value") = "Unrelated University"; case "country" => org("locations")(0)("geonames_details")("country_code") = "GB"; case "city" => org("locations")(0)("geonames_details")("name") = "London"; case _ => org("id") = "https://ror.org/000000000" }
      assertEquals(cities(new LocationEnricher(alternateRoot, fetchJson = _ => org).enrich(original)._1).size, 0)
    }
  }
  test("reviewed non-host portal and ambiguous consortium remain unresolved on repeated passes") {
    val root = testRoot(); Files.copy(Paths.get("data/institution-locations.json"), root.resolve("data/institution-locations.json"))
    val portal = record("", Seq("PS"), "Birzeit University – External Scholarships Portal"); portal("id") = "scholarpal-06b303eaaa252f9cf169fd66"; portal("description") = "financial aid and external scholarship matching for Palestinian students"
    val replies = new Replies; val resolver = new LocationEnricher(root, fetchJson = replies.get)
    assertEquals(resolver.enrich(portal)._2.head("reason"), Str("scholarship_portal_not_study_host")); assertEquals(replies.urls.size, 0)
    val reference = ujson.read(Files.readString(root.resolve("data/institution-locations.json")))("records")("finder-2948")
    val consortium = record(countries = Seq.empty); reference("match").obj.foreach { case (k, v) => consortium(k) = v }; consortium("id") = "finder-2948"
    replies.values("Aix-Marseille University") = Seq(organization("Aix-Marseille University", "FR"))
    val (first, _) = resolver.enrich(consortium); val (second, audit) = resolver.enrich(first)
    assertEquals(first("countries"), Arr("FR")); assertEquals(second, first); assert(audit.exists(d => str(d, "reason") == "ambiguous_ror_identity"))
  }
  test("proposal is read-only, deterministic with cache-only and includes complete audit artifacts") {
    val root = testRoot(); val input = root.resolve("input.jsonl"); Files.writeString(input, ujson.write(record()) + "\n")
    val first = Enrichment.propose(Settings(root = root), input.toString, root.resolve(".runtime/out1").toString, cacheOnly = true, maxRequests = 0)
    val second = Enrichment.propose(Settings(root = root), input.toString, root.resolve(".runtime/out2").toString, cacheOnly = true, maxRequests = 0)
    assertEquals(first("api_requests"), ujson.Num(0)); assertEquals(first("proposal_sha256"), second("proposal_sha256")); assertEquals(first("incomplete"), ujson.Bool(true))
    Seq("proposed.jsonl", "enriched-all.jsonl", "report.json", "unresolved-named.json").foreach(name => assert(Files.exists(root.resolve(".runtime/out1").resolve(name))))
    assertEquals(Files.readAllLines(input).size(), 1)
  }
  test("location proposals apply guarded source curation before country and host checks") {
    val root = testRoot(); val input = root.resolve("input.jsonl"); val item = record(countries = Seq.empty)
    Files.writeString(input, ujson.write(item) + "\n")
    Files.writeString(root.resolve("data/curation.json"), """{"test-award":{"_match":{"title":"Alpha Masters","provider":"Alpha University","countries":[]},"countries":["DE"]}}""")
    val report = Enrichment.propose(Settings(root = root), input.toString, root.resolve(".runtime/out").toString, cacheOnly = true, maxRequests = 0)
    assertEquals(report("records")(0)("countries_before"), Arr())
    assertEquals(report("records")(0)("countries_after_curation"), Arr("DE"))
    assertEquals(report("records")(0)("decisions")(0)("reason"), Str("cache_miss"))
    assertEquals(Domain.scholarship(ujson.read(Files.readString(input)))("countries"), Arr())
  }
  test("PROLAW corrects the former Coverdell country marker on replay and keeps other schools separate") {
    val root = java.nio.file.Paths.get("").toAbsolutePath
    val source = record("Loyola University Chicago School of Law", Seq("US"), "Paul D. CoverdellFellowship")
    source("id") = "iefa-3660"
    val resolver = new LocationEnricher(root, allowNetwork = false)
    val old = resolver.enrich(source, useRor = false)._1
    assertEquals(arr(old, "placements").map(_("id").str), Seq("country-US"))
    val corrected = resolver.enrich(Enrichment.curate(old, root))._1
    assertEquals(corrected("countries"), Arr("IT"))
    assertEquals(arr(corrected, "placements").map(_("id").str), Seq("country-IT"))
    assertEquals(corrected("degrees"), Arr("master"))
    assertEquals(corrected("funding"), Str("partial"))
    assertEquals(resolver.enrich(Enrichment.curate(corrected, root))._1, corrected)
    old("provider") = "Another campus"
    assertEquals(Enrichment.curate(old, root), old)
  }
  test("a different PROLAW deadline does not disable independent country curation or overwrite the new date") {
    val root = java.nio.file.Paths.get("").toAbsolutePath
    val source = record("Rule of Law for Development Program (PROLAW)", Seq.empty, "Rule ofLaw Scholarship")
    source("id") = "iefa-3659"
    source("deadline_text") = "10 August 2028"
    source("deadline") = "2028-08-10"
    val corrected = Enrichment.curate(source, root)
    assertEquals(corrected("countries"), Arr("IT"))
    assertEquals(corrected("deadline_text"), Str("10 August 2028"))
    assertEquals(corrected("deadline"), Str("2028-08-10"))
  }
}
