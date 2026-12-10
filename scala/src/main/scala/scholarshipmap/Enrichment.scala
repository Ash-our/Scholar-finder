package scholarshipmap

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scholarshipmap.collectors.{Json, LocationEnricher}
import scala.collection.mutable
import scala.jdk.CollectionConverters._
import ujson.{Arr, Null, Obj, Str, Value}

object Enrichment {
  import Json._
  def curate(record: Obj): Obj = curate(record, Settings.load().root)
  def curate(record: Obj, root: Path): Obj = {
    val curation = LocationEnricher.readJson(root.resolve("data/curation.json"))
    val rules = curation.obj.get(str(record, "id")).toSeq.flatMap {
      case a: Arr => a.arr.toSeq
      case single => Seq(single)
    }
    // Match each independent correction against the source, before applying any of them.
    val matched = rules.filter(_.obj.get("_match").exists(expected => expected.obj.nonEmpty &&
      expected.obj.forall { case (key, value) =>
        record.obj.get(key).exists(actual => actual == value || value.arrOpt.exists(_.contains(actual)))
      }))
    if (matched.isEmpty) return record
    val updated = copy(record)
    matched.foreach(_.obj.foreach { case (key, value) => if (key != "_match") updated(key) = value })
    val removedCountries = arr(record, "countries").toSet -- arr(updated, "countries")
    if (removedCountries.nonEmpty)
      updated("placements") = Arr.from(arr(updated, "placements").filterNot(p =>
        str(p, "precision") == "country" && removedCountries.contains(p("country"))))
    Domain.scholarship(updated)
  }
  def attach(record: Obj, config: Settings, useRor: Boolean = true): Obj = new LocationEnricher(config.root).enrich(record, useRor)._1
  private def coverage(records: Seq[Obj]): Obj = {
    val placements = records.flatMap(record => arr(record, "placements").filter(p => str(p, "precision") != "country"))
    Obj("records" -> records.size, "records_with_institution_locations" -> records.count(r => arr(r, "placements").exists(p => str(p, "precision") != "country")), "records_without_institution_locations" -> records.count(r => !arr(r, "placements").exists(p => str(p, "precision") != "country")), "institution_placements" -> placements.size, "unique_institution_locations" -> placements.map(p => (p("source_url"), p("lat"), p("lon"))).distinct.size, "unique_city_coordinates" -> placements.map(p => (p("lat"), p("lon"))).distinct.size)
  }
  private def unresolvedHosts(unresolved: Seq[Obj]): (Seq[Obj], Seq[Obj]) = {
    val namedReasons = Set("destination_country_conflict", "source_identity_conflict", "programme_campus_requires_review", "no_compatible_city_coordinates", "ambiguous_ror_identity")
    val nonHosts = "(?i)participating|German university|University or college in Taiwan|Japanese (?:universities|language institutions)|Partnering higher|consortium|American Institute for Boys and Men|Midlands Graduate School|CGIAR|College JumpStart".r
    val classified = unresolved.map { entry =>
      val decision = entry("decision"); val query = str(decision, "query", Option(str(entry, "provider")).filter(_.nonEmpty).getOrElse(str(entry, "title"))); val reason = str(decision, "reason")
      val named = !Set("Keough School of Global Affairs", "Harvard Kennedy School")(query) && (namedReasons(reason) || (reason == "no_exact_ror_name_or_reviewed_alias" && "(?i)universit|institut|istituto|college|school|library|centre|center|bibliothek|fraunhofer|\\bIED\\b".r.findFirstIn(query).nonEmpty && nonHosts.findFirstIn(query).isEmpty))
      val compact = Obj("id" -> entry("id"), "name" -> query, "reason" -> reason, "evidence_url" -> str(decision, "evidence_url", str(entry, "official_url", str(entry, "source_url"))))
      decision.obj.get("required_city").foreach(value => compact("required_city") = value)
      (named, compact)
    }
    (classified.filter(_._1).map(_._2), classified.filterNot(_._1).map(_._2))
  }
  /** Produces review files only; this workflow never opens Mongo or Kafka. */
  def propose(config: Settings, input: String, output: String, cacheOnly: Boolean, maxRequests: Int): Value = {
    val inputPath = Paths.get(input).toAbsolutePath.normalize(); val outputPath = Paths.get(output).toAbsolutePath.normalize()
    val lines = Files.readAllLines(inputPath, StandardCharsets.UTF_8).asScala.filter(_.trim.nonEmpty)
    val original = lines.map(line => Domain.scholarship(ujson.read(line))).toSeq
    val enricher = new LocationEnricher(config.root, allowNetwork = !cacheOnly, maxRequests = maxRequests)
    val enriched = mutable.ArrayBuffer.empty[Obj]; val changed = mutable.ArrayBuffer.empty[Obj]; val audit = mutable.ArrayBuffer.empty[Obj]
    original.zipWithIndex.foreach { case (record, index) =>
      val curated = curate(record, config.root)
      val (result, decisions) = enricher.enrich(curated); enriched += result
      if (result != record) changed += result
      audit += Obj("id" -> record("id"), "title" -> record("title"), "provider" -> record("provider"), "source_url" -> record("source_url"), "official_url" -> record("official_url"), "countries_before" -> record("countries"), "countries_after_curation" -> curated("countries"), "countries_after" -> result("countries"), "changed" -> (result != record), "decisions" -> Arr.from(decisions), "added_placements" -> Arr.from(arr(result, "placements").filterNot(p => arr(record, "placements").contains(p))), "removed_placements" -> Arr.from(arr(record, "placements").filterNot(p => arr(result, "placements").contains(p))))
      if ((index + 1) % 25 == 0) println(s"Processed ${index + 1}/${original.size}; API requests ${enricher.requests}; changed ${changed.size}")
    }
    Files.createDirectories(outputPath)
    def jsonl(records: Seq[Obj]): String = records.map(ujson.write(_)).mkString("", "\n", if (records.nonEmpty) "\n" else "")
    val proposal = jsonl(changed.toSeq)
    Files.writeString(outputPath.resolve("proposed.jsonl"), proposal, StandardCharsets.UTF_8)
    Files.writeString(outputPath.resolve("enriched-all.jsonl"), jsonl(enriched.toSeq), StandardCharsets.UTF_8)
    val unresolved = audit.flatMap(entry => arr(entry, "decisions").filter(d => str(d, "status") == "unresolved").map(d => merge(entry, Obj("decision" -> d)))).toSeq
    val classifiedLocations = audit.flatMap(entry => arr(entry, "decisions").filter(d => str(d, "status") == "not_applicable").map(d => merge(entry, Obj("decision" -> d)))).toSeq
    val reasons = Obj.from(unresolved.groupBy(entry => str(entry("decision"), "reason")).toSeq.sortBy(_._1).map { case (reason, entries) => reason -> ujson.Num(entries.size) })
    val (namedHosts, otherHosts) = unresolvedHosts(unresolved)
    val reviewReasons = Set("destination_country_conflict", "source_identity_conflict", "programme_campus_requires_review", "no_compatible_city_coordinates")
    val uniqueLocations = enriched.flatMap(record => arr(record, "placements").filter(p => str(p, "precision") != "country")).groupBy(p => (p("source_url"), p("lat"), p("lon"))).values.map(_.head).toSeq.sortBy(p => (str(p, "source_url"), p("lat").num, p("lon").num))
    val incomplete = enricher.failures.nonEmpty || reasons.obj.keys.exists(reason => Set("cache_miss", "request_budget_exhausted")(reason) || reason.startsWith("incomplete_search_"))
    val report = Obj("input" -> inputPath.toString, "input_sha256" -> sha256(Files.readString(inputPath, StandardCharsets.UTF_8)), "proposal_sha256" -> sha256(proposal), "changed_records" -> changed.size, "before" -> coverage(original), "after" -> coverage(enriched.toSeq), "api_requests" -> enricher.requests, "cache_hits" -> enricher.cacheHits, "cache_only" -> cacheOnly, "ror_cache_query_count" -> enricher.cache.obj.size, "unresolved_named_institutions" -> Arr.from(namedHosts), "generic_online_non_host_or_located_parent" -> Arr.from(otherHosts), "reviewed_location_classifications" -> Arr.from(classifiedLocations), "unresolved_reasons" -> reasons, "request_failures" -> Arr.from(enricher.failures), "source_corrections_requiring_review" -> Arr.from(unresolved.filter(entry => reviewReasons(str(entry("decision"), "reason")))), "unique_locations" -> Arr.from(uniqueLocations), "records" -> Arr.from(audit), "unresolved" -> Arr.from(unresolved), "incomplete" -> incomplete)
    Files.writeString(outputPath.resolve("report.json"), ujson.write(report, indent = 2), StandardCharsets.UTF_8)
    Files.writeString(outputPath.resolve("unresolved-named.json"), ujson.write(Arr.from(namedHosts), indent = 2), StandardCharsets.UTF_8)
    report
  }
}
