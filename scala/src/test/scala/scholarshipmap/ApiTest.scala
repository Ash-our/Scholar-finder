package scholarshipmap

import java.io.{BufferedReader, InputStreamReader}
import java.net.{Socket, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.time.Instant
import java.util.zip.GZIPInputStream
import munit.FunSuite
import scala.jdk.CollectionConverters._
import scholarshipmap.MongoRepository.ActivityCursor
import ujson.{Arr, Obj, Value}

class ApiTest extends FunSuite {
  import CatalogFixtures._
  private val http = HttpClient.newBuilder().build()
  private class ReadRepository(val items: Seq[Obj]) extends Api.Repository {
    var lastQuery: Obj = Obj()
    override def ping(): Boolean = true
    override def records(query: Obj): Seq[Obj] = { lastQuery = query; items }
    override def get(key: String): Option[Obj] = items.find(_("id").str == key)
  }
  private case class Result(status: Int, value: Value, raw: HttpResponse[Array[Byte]])
  private def call(server: Api.Running, path: String, body: Option[String] = None, method: String = "", headers: Seq[(String, String)] = Seq.empty): Result = {
    val builder = HttpRequest.newBuilder(URI.create(s"http://127.0.0.1:${server.port}$path"))
    headers.foreach { case (key, value) => builder.header(key, value) }
    if (body.nonEmpty) builder.header("Content-Type", "application/json")
    val chosenMethod = if (method.nonEmpty) method else if (body.nonEmpty) "POST" else "GET"
    builder.method(chosenMethod, body.map(HttpRequest.BodyPublishers.ofString(_, UTF_8)).getOrElse(HttpRequest.BodyPublishers.noBody()))
    val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
    val bytes = if (response.headers().firstValue("Content-Encoding").orElse("") == "gzip") {
      val gzip = new GZIPInputStream(new java.io.ByteArrayInputStream(response.body()))
      try gzip.readAllBytes() finally gzip.close()
    } else response.body()
    val value = try ujson.read(bytes) catch { case _: Exception => ujson.Str(new String(bytes, UTF_8)) }
    Result(response.statusCode(), value, response)
  }
  private def withServer(repo: Api.Repository)(run: (Api.Running, Path) => Unit): Unit = {
    val root = Files.createTempDirectory("scholarship-api-test-")
    val config = Settings(root = root, mongoDatabase = "api_contract_demo", corsOrigins = "https://allowed.test")
    val server = Api.start(config, "127.0.0.1", 0, repo, () => now, initialize = false)
    try run(server, root)
    finally {
      server.close()
      val paths = Files.walk(root)
      try paths.iterator().asScala.toSeq.sortBy(_.getNameCount).reverse.foreach(Files.delete(_)) finally paths.close()
    }
  }

  test("group only reviewed calls before pagination, keeping each original independently searchable") {
    val galway = scala.util.Using.resource(getClass.getResourceAsStream("/approved-duplicates.json")) { stream =>
      ujson.read(stream.readAllBytes()).arr.find(_("left")("id").str == "finder-6240").get
    }
    val pair = Seq("left", "right").map { side =>
      val fields = Obj.from(galway(side).obj)
      fields("official_verified_at") = ujson.Null
      fields("identity_resolved") = false
      fields("verification_note") = "Checked " + side
      award(fields)
    }
    val repo = new ReadRepository(pair)
    withServer(repo) { (server, _) =>
      val page = call(server, "/api/scholarships?status=all&limit=1").value
      assertEquals(page("total").num, 1.0)
      assertEquals(page("items")(0)("id").str, "finder-6240")
      assertEquals(page("items")(0)("related_listings")(0)("deadline").str, "2027-02-02")
      assertEquals(page("status_counts")("unverified").num, 1.0)
      assertEquals(page("map")("unverified_listing_count").num, 1.0)
      assertEquals(call(server, "/api/scholarships?status=all&offset=1").value("items"), Arr())
      assertEquals(call(server, "/api/scholarships?status=all&view=listings").value("total").num, 2.0)
      val second = call(server, "/api/scholarships?q=International").value("items")(0)
      assertEquals(second("deadline").str, "2027-02-02")
      assertEquals(second("related_listings")(0)("id").str, "finder-6240")
      pair.foreach { row =>
        val detail = call(server, "/api/scholarships/" + row("id").str).value
        assertEquals(detail("id"), row("id"))
        assertEquals(detail("verification_note"), row("verification_note"))
        assertEquals(detail("related_listings")(0)("source_url"), pair.find(_ != row).get("source_url"))
        assert(!detail("related_listings")(0).obj.contains("related_listings"))
        assert(!detail.obj.contains("review_id"))
      }
      pair.head("cycle") = "2028"
      assertEquals(call(server, "/api/scholarships?status=all").value("total").num, 2.0)
    }
  }

  test("catalogue/map filters agree, pagination counts all matches, and current status is projected") {
    val record = award(Obj("placements" -> Arr(placement("berlin"))))
    withServer(new ReadRepository((0 until 3).map(i => award(Obj("id" -> i.toString, "placements" -> record("placements")))))) { (server, _) =>
      val result = call(server, "/api/scholarships?country=de&status=open&limit=1&offset=1")
      assertEquals(result.status, 200)
      assertEquals(result.value("total").num.toInt, 3)
      assertEquals(result.value("items").arr.size, 1)
      assertEquals(result.value("items")(0)("id").str, "1")
      assertEquals(result.value("confirmed_count").num.toInt, 3)
      assertEquals(result.value("status_counts"), Obj("open" -> 3))
      assertEquals(result.value("map")("groups")(0)("scholarship_ids"), Arr("0", "1", "2"))
      assertEquals(call(server, "/api/map?country=GB").value("groups"), Arr())
      assertEquals(call(server, "/api/scholarships?bbox=10,50,15,54").value("total").num.toInt, 3)
      assertEquals(call(server, "/api/scholarships?bbox=-10,40,0,45").value("total").num.toInt, 0)
      assertEquals(Instant.parse(result.value("generated_at").str), now)
    }
  }
  test("selected country trims map placements while preserving full scholarship provenance") {
    val record = award(Obj("countries" -> Arr("DE", "NL"), "placements" -> Arr(placement("de"), placement("nl", "NL"))))
    withServer(new ReadRepository(Seq(record))) { (server, _) =>
      assertEquals(call(server, "/api/map").value("countries").arr.map(_("country").str).toSeq, Seq("DE", "NL"))
      val result = call(server, "/api/scholarships?country=DE").value
      assertEquals(result("map")("groups").arr.map(_("country").str).toSeq, Seq("DE"))
      assertEquals(result("items")(0)("placements").arr.size, 2)
    }
  }
  test("discovery excludes closed listings and ranks verified open before unknown deadlines") {
    val unknown = award(Obj("id" -> "unknown", "official_verified_at" -> ujson.Null, "deadline" -> "2026-12-01"))
    val closed = award(Obj("id" -> "closed", "deadline" -> "2026-11-01"))
    withServer(new ReadRepository(Seq(unknown, closed, award()))) { (server, _) =>
      val result = call(server, "/api/scholarships").value
      assertEquals(result("items").arr.map(_("id").str).toSeq, Seq("award-a-2027", "unknown"))
      assertEquals(result("status_counts"), Obj("open" -> 1, "unverified" -> 1))
      assertEquals(call(server, "/api/scholarships?status=all").value("total").num.toInt, 3)
      assertEquals(call(server, "/api/scholarships?status=closed").value("items")(0)("id").str, "closed")
    }
  }
  test("deadline ordering uses absolute instants and newest/added/title use the specified field") {
    val later = award(Obj("id" -> "later", "title" -> "Zulu", "deadline" -> "2026-12-01T09:00:00-06:00", "fetched_at" -> "2026-11-26T12:00:00.000001Z", "added_at" -> "2026-11-25T12:00:00Z"))
    val earlier = award(Obj("id" -> "earlier", "title" -> "Alpha", "deadline" -> "2026-12-01T14:00:00+01:00", "fetched_at" -> "2026-11-26T12:00:00.000002Z"))
    withServer(new ReadRepository(Seq(later, earlier))) { (server, _) =>
      assertEquals(call(server, "/api/scholarships").value("items").arr.map(_("id").str).toSeq, Seq("earlier", "later"))
      assertEquals(call(server, "/api/scholarships?sort=newest").value("items")(0)("id").str, "earlier")
      assertEquals(call(server, "/api/scholarships?sort=added").value("items")(0)("id").str, "later")
      assertEquals(call(server, "/api/scholarships?sort=title").value("items")(0)("id").str, "earlier")
    }
  }
  test("catalogue accepts the complete legacy Domain date contract without HTTP 500 errors") {
    val records = Seq(award(Obj("id" -> "basic", "deadline" -> "20261214")), award(Obj("id" -> "date-z", "deadline" -> "2026-12-14Z")),
      award(Obj("id" -> "opening", "opens_at" -> "20261201")))
    withServer(new ReadRepository(records)) { (server, _) =>
      val result = call(server, "/api/scholarships?status=all")
      assertEquals(result.status, 200)
      assertEquals(result.value("total").num.toInt, 3)
      assertEquals(result.value("status_counts"), Obj("open" -> 2, "upcoming" -> 1))
    }
  }
  test("filters treat search as literal text, enforce eligibility and handle antimeridian bounds") {
    val literal = award(Obj("title" -> "Award [A]", "placements" -> Arr(placement("east", lon = 175), placement("west", lon = -175))))
    val repo = new ReadRepository(Seq(literal))
    withServer(repo) { (server, _) =>
      assertEquals(call(server, "/api/scholarships?q=%5BA%5D&degree=master&field=engineering&funding=full&placement=west&bbox=170,50,-170,54").value("total").num.toInt, 1)
      assertEquals(repo.lastQuery("$or")(0)("title")("$regex").str, "\\Q[A]\\E")
      Seq("degree=bachelor", "field=medicine", "funding=partial", "placement=absent", "q=other").foreach { filter =>
        assertEquals(call(server, s"/api/scholarships?$filter").value("total").num.toInt, 0)
      }
    }
  }
  test("POST scholarships explains matches and shares profile filtering with the map") {
    withServer(new ReadRepository(Seq(award(Obj("placements" -> Arr(placement("berlin"))))))) { (server, _) =>
      val body = ujson.write(profile())
      val result = call(server, "/api/scholarships", Some(body))
      assertEquals(result.status, 200)
      assert(result.value("items")(0)("match")("reasons").arr.nonEmpty)
      assertEquals(result.value("items")(0)("match")("score").num, 100.0)
      assertEquals(call(server, "/api/map", Some(body)).value, result.value("map"))
      val incompatible = Some(ujson.write(profile(Obj("nationality" -> "CA"))))
      assertEquals(call(server, "/api/scholarships", incompatible).value("total").num.toInt, 0)
      assertEquals(call(server, "/api/map", incompatible).value("groups"), Arr())
      assertEquals(call(server, "/api/scholarships?country=GB", Some(body)).value("total").num.toInt, 0)
      val ordinary = call(server, "/api/scholarships").value
      assert(!ordinary("items")(0).obj.contains("match"))
      assertEquals(call(server, "/api/map").value, ordinary("map"))
    }
  }
  test("only the shared catalogue, map and insights routes accept profiles") {
    withServer(new ReadRepository(Seq(award()))) { (server, _) =>
      val invalid = profile(); invalid("gpa") = 105
      Seq("/api/scholarships", "/api/map", "/api/insights").foreach { path =>
        assertEquals(call(server, path, Some(ujson.write(invalid))).status, 422)
        val unsupported = call(server, path, method = "PUT")
        assertEquals(unsupported.status, 405)
        assertEquals(unsupported.raw.headers().firstValue("Allow").orElse(""), "GET, POST")
      }
      Seq("/api/recommendations", "/api/personalized-insights").foreach { path =>
        assertEquals(call(server, path).status, 404)
        assertEquals(call(server, path, Some(ujson.write(profile()))).status, 404)
      }
      assertEquals(call(server, "/api/scholarships/award-a-2027", Some(ujson.write(profile()))).status, 405)
    }
  }
  test("health, metadata, detail, sources and live stream retain public contracts") {
    val event = Obj("event_id" -> "event-1", "scholarship_id" -> "award-a-2027", "processed_at" -> now.toString, "observed_at" -> now.toString,
      "source_id" -> "official", "title" -> "Award", "mode" -> "live", "event_type" -> "discovered", "applied" -> true,
      "transport" -> Obj("topic" -> "scholarships.raw", "partition" -> 0, "offset" -> 2))
    val repo = new ReadRepository(Seq(award())) {
      override def sourceStatus(): Seq[Obj] = Seq(Obj("source_id" -> "official", "status" -> "ok"))
      override def streamStatus(): Value = Obj("processed_events" -> 1, "invalid_events" -> 0, "windows" -> Arr(), "processor_connected" -> true)
      override def recentEvents(limit: Int, before: Option[ActivityCursor]): Seq[Obj] = Seq(event).take(limit)
    }
    withServer(repo) { (server, _) =>
      assertEquals(call(server, "/api/health").value, Obj("status" -> "ok", "application" -> "scholarship-map", "implementation" -> "Scala", "storage" -> "mongodb", "database" -> "api_contract_demo"))
      val metadata = call(server, "/api/meta").value
      assertEquals(metadata("mode").str, "replay")
      assertEquals(metadata("countries").arr.size, 249)
      assertEquals(metadata("local_stop_available"), ujson.Bool(false))
      assertEquals(call(server, "/api/scholarships/award-a-2027").value("application_state").str, "open")
      val sources = call(server, "/api/sources").value
      assertEquals(sources("sources").arr.size, 14)
      assertEquals(sources("sources").arr.find(_("id").str == "official").get("last_run")("status").str, "ok")
      assertEquals(sources("sources")(0)("last_run"), ujson.Null)
      val activity = call(server, "/api/stream/activity?limit=1").value
      assertEquals(activity("events")(0), event)
      assertEquals(activity("next_cursor"), ujson.Null)
      assert(activity("streaming")("processor_connected").bool)
      assert(!activity("events")(0).obj.contains("scholarship"))
      assertEquals(call(server, "/api/scholarships/missing").status, 404)
    }
  }
  test("activity returns stable cursors without changing the default feed limit") {
    val events = Seq("z", "y", "x").map(id => Obj("event_id" -> id, "processed_at" -> now.toString))
    val repo = new ReadRepository(Seq.empty) {
      override def recentEvents(limit: Int, before: Option[ActivityCursor]): Seq[Obj] = {
        before.foreach(cursor => assertEquals(cursor.processedAt, now))
        events.filter(event => before.forall(_.eventId > event("event_id").str)).take(limit)
      }
    }
    withServer(repo) { (server, _) =>
      val page = call(server, "/api/stream/activity?limit=1")
      assertEquals(page.status, 200)
      assertEquals(page.raw.headers().firstValue("Cache-Control").orElse(""), "no-store")
      assertEquals(page.value("events"), Arr(events.head))
      val rest = call(server, s"/api/stream/activity?cursor=${page.value("next_cursor").str}")
      assertEquals(rest.status, 200)
      assertEquals(rest.value("events"), Arr.from(events.tail))
      assertEquals(rest.value("next_cursor"), ujson.Null)
      Seq("", "%21", "AAAA", "bm90LWEtdGltZTppZA", "a" * 1025).foreach { cursor =>
        assertEquals(call(server, s"/api/stream/activity?cursor=$cursor").status, 422)
      }
    }
  }
  test("duplicate decisions and their notes are available only through the same-origin local POST") {
    var received = Vector.empty[Value]
    val repo = new ReadRepository(Seq.empty) {
      override def duplicateReviews(input: Value, at: Instant): Obj = {
        assertEquals(at, now)
        received :+= input
        Obj("items" -> Arr(Obj("status" -> "pending")))
      }
    }
    withServer(repo) { (server, _) =>
      val path = "/api/local/duplicate-reviews"
      val headers = Seq("Origin" -> s"http://127.0.0.1:${server.port}", "X-ScholarFinder-Action" -> "review")
      val list = Obj("action" -> "list")
      val save = Obj("review_id" -> ("a" * 64), "version" -> 0, "status" -> "approved", "note" -> "Same call")
      assertEquals(call(server, path).status, 405)
      val preflight = call(server, path, method = "OPTIONS", headers = Seq("Origin" -> "https://allowed.test"))
      assertEquals(preflight.status, 405)
      assert(!preflight.raw.headers().firstValue("Access-Control-Allow-Origin").isPresent)
      for (bad <- Seq(headers.tail, headers.init, headers.tail :+ ("Origin" -> "https://allowed.test"),
          headers.init :+ ("X-ScholarFinder-Action" -> "stop"))) {
        val rejected = call(server, path, Some(save.render()), headers = bad)
        assertEquals(rejected.status, 403)
        assert(!rejected.raw.headers().firstValue("Access-Control-Allow-Origin").isPresent)
      }
      assertEquals(call(server, path, Some("{"), headers = headers).status, 422)
      assertEquals(call(server, path, Some("a" * 65537), headers = headers).status, 413)
      assertEquals(received.size, 0)
      for (body <- Seq(list, save)) {
        val result = call(server, path, Some(body.render()), headers = headers)
        assertEquals(result.status, 200)
        assertEquals(result.value("items")(0)("status").str, "pending")
        assertEquals(result.raw.headers().firstValue("Cache-Control").get(), "no-store")
      }
      assertEquals(received, Vector[Value](list, save))
    }
  }

  test("local stop rejects cross-site requests and does not enable CORS") {
    withServer(new ReadRepository(Seq.empty)) { (server, _) =>
      val path = "/api/local/stop"
      val origin = s"http://127.0.0.1:${server.port}"
      val headers = Seq("Origin" -> origin, "X-ScholarFinder-Action" -> "stop")
      assertEquals(call(server, path).status, 405)
      val preflight = call(server, path, method = "OPTIONS", headers = Seq("Origin" -> "https://allowed.test"))
      assertEquals(preflight.status, 405)
      assert(!preflight.raw.headers().firstValue("Access-Control-Allow-Origin").isPresent)
      assertEquals(call(server, path, method = "POST", headers = headers.drop(1)).status, 403)
      assertEquals(call(server, path, method = "POST", headers = headers.take(1)).status, 403)
      val unrelated = call(server, path, method = "POST", headers = headers.drop(1) :+ ("Origin" -> "https://allowed.test"))
      assertEquals(unrelated.status, 403)
      assert(!unrelated.raw.headers().firstValue("Access-Control-Allow-Origin").isPresent)
      assertEquals(call(server, path, method = "POST", headers = headers).status, 404)

      val socket = new Socket("127.0.0.1", server.port)
      try {
        socket.setSoTimeout(5000)
        val wrongHost = s"unrelated.test:${server.port}"
        val raw = s"POST $path HTTP/1.1\r\nHost: $wrongHost\r\nOrigin: http://$wrongHost\r\nX-ScholarFinder-Action: stop\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        socket.getOutputStream.write(raw.getBytes(UTF_8))
        val reader = new BufferedReader(new InputStreamReader(socket.getInputStream, UTF_8))
        assert(reader.readLine().startsWith("HTTP/1.1 403"))
      } finally socket.close()
    }
  }
  test("SQL insights apply current filters and profile over the exact materialized run") {
    val repo = new ReadRepository(Seq(award(), award(Obj("id" -> "uk", "countries" -> Arr("GB"), "degrees" -> Arr("bachelor"))))) {
      override def insights(): Option[Obj] = Some(Obj("snapshot_run_id" -> "test-snapshot", "computed_at" -> now.toString, "engine" -> "Spark SQL", "near_duplicate_pairs" -> 2))
      override def insightRecords(query: Obj, runId: String): Seq[Obj] = { assertEquals(runId, "test-snapshot"); items }
    }
    withServer(repo) { (server, _) =>
      val result = call(server, "/api/insights?country=DE").value
      assert(result("ready").bool)
      assertEquals(result("data")("total_listings").num.toInt, 1)
      assertEquals(result("data")("by_country"), Arr(Obj("country" -> "DE", "opportunities" -> 1)))
      assertEquals(result("data")("near_duplicate_pairs").num.toInt, 2)
      assertEquals(result("data")("upcoming_deadlines")(0)("id").str, "award-a-2027")
      val personalized = call(server, "/api/insights", Some(ujson.write(profile()))).value
      assertEquals(personalized("data")("total_listings").num.toInt, 1)
      assertEquals(call(server, "/api/insights?country=GB", Some(ujson.write(profile()))).value("data")("total_listings").num.toInt, 0)
      assertEquals(call(server, "/api/insights").value("data")("total_listings").num.toInt, 2)
    }
    withServer(new ReadRepository(Seq.empty)) { (server, _) =>
      assertEquals(call(server, "/api/insights").value, Obj("ready" -> false, "data" -> ujson.Null))
    }
  }
  test("bounded invalid filters and malformed/oversize JSON return useful JSON errors") {
    withServer(new ReadRepository(Seq(award()))) { (server, _) =>
      Seq("limit=50000", "limit=abc", "offset=-1", "status=fake", "sort=fake", "country=NOT", "q=" + "a" * 121,
        "bbox=oops", "bbox=NaN,0,1,2", "bbox=0,90,10,20", "bbox=0,0,181,10").foreach { filter =>
        val result = call(server, s"/api/scholarships?$filter")
        assertEquals(result.status, 422, filter)
        assert(result.value("detail").str.nonEmpty)
      }
      Seq("{", "null", "[]", "{}", "{\"nationality\":\"NOT\"}").foreach { body =>
        assertEquals(call(server, "/api/scholarships", Some(body)).status, 422)
      }
      assertEquals(call(server, "/api/scholarships", Some("[" * 1000 + "]" * 1000)).status, 422)
      assertEquals(call(server, "/api/scholarships", Some(" " * 65537)).status, 413)
      assertEquals(call(server, "/api/scholarships?x=" + "a" * 8193).status, 414)
      assertEquals(call(server, "/api/stream/activity?limit=0").status, 422)
      assertEquals(call(server, "/api/unknown").status, 404)
      assertEquals(call(server, "/api/sources", method = "POST").status, 405)
    }
  }
  test("CORS admits configured origins and the frontend Pinggy header and retains JSON outage errors") {
    withServer(new ReadRepository(Seq.empty) { override def ping(): Boolean = throw new com.mongodb.MongoException("unavailable") }) { (server, _) =>
      val requestHeaders = Seq("Origin" -> "https://allowed.test", "Access-Control-Request-Method" -> "POST", "Access-Control-Request-Headers" -> "Content-Type,X-Pinggy-No-Screen")
      val preflight = call(server, "/api/scholarships", method = "OPTIONS", headers = requestHeaders)
      assertEquals(preflight.status, 204)
      assertEquals(preflight.raw.headers().firstValue("Access-Control-Allow-Origin").orElse(""), "https://allowed.test")
      assert(preflight.raw.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("X-Pinggy-No-Screen"))
      assertEquals(call(server, "/api/meta", method = "OPTIONS", headers = requestHeaders.filterNot(_._1 == "Origin") :+ ("Origin" -> "https://blocked.test")).status, 400)
      val outage = call(server, "/api/health", headers = Seq("Origin" -> "https://allowed.test"))
      assertEquals(outage.status, 503)
      assertEquals(outage.value("detail").str, "قاعدة البيانات غير متاحة حاليًا، حاول لاحقًا")
      assertEquals(outage.raw.headers().firstValue("Access-Control-Allow-Origin").orElse(""), "https://allowed.test")
    }
  }
  test("frontend and GeoJSON are safely served with gzip and HEAD support") {
    withServer(new ReadRepository(Seq.empty)) { (server, root) =>
      val dist = root.resolve("frontend/dist")
      Files.createDirectories(dist.resolve("assets"))
      Files.createDirectories(dist.resolve("data"))
      Files.writeString(dist.resolve("index.html"), "<!doctype html><html lang=ar>خريطة المنح</html>", UTF_8)
      Files.writeString(dist.resolve("assets/app.js"), "a" * 1000, UTF_8)
      Files.writeString(dist.resolve("data/countries.geojson"), "{\"type\":\"FeatureCollection\",\"features\":[]}", UTF_8)
      Files.writeString(root.resolve(".env"), "PRIVATE=true", UTF_8)
      val home = call(server, "/")
      assertEquals(home.status, 200)
      Seq("/live", "/live/").foreach { path =>
        val live = call(server, path)
        assertEquals(live.status, 200)
        assertEquals(live.value, home.value)
      }
      assertEquals(call(server, "/live/missing.js").status, 404)
      val geo = call(server, "/data/countries.geojson")
      assertEquals(geo.status, 200)
      assertEquals(geo.value("type").str, "FeatureCollection")
      assert(geo.raw.headers().firstValue("Content-Type").orElse("").startsWith("application/geo+json"))
      assertEquals(call(server, "/data/other.json").status, 404)
      assertEquals(call(server, "/%2e%2e/.env").status, 404)
      assertEquals(call(server, "/assets/%2e%2e/%2e%2e/.env").status, 404)
      assertEquals(call(server, "/.env").status, 404)
      assertEquals(call(server, "/assets/app.js", method = "HEAD").raw.body().length, 0)
      val gzip = call(server, "/assets/app.js", headers = Seq("Accept-Encoding" -> "gzip"))
      assertEquals(gzip.raw.headers().firstValue("Content-Encoding").orElse(""), "gzip")
      assertEquals(gzip.value.str.length, 1000)
      val noGzip = call(server, "/assets/app.js", headers = Seq("Accept-Encoding" -> "gzip;q=0"))
      assert(!noGzip.raw.headers().firstValue("Content-Encoding").isPresent)
    }
  }
  test("tracked real world GeoJSON is served from the frontend build layout") {
    val projectRoot = Seq(Paths.get(".").toAbsolutePath.normalize(), Paths.get("..").toAbsolutePath.normalize())
      .find(root => Files.isRegularFile(root.resolve("frontend/public/data/countries.geojson"))).get
    val root = Files.createTempDirectory("scholarship-world-asset-test-")
    val data = root.resolve("frontend/dist/data")
    Files.createDirectories(data)
    Files.copy(projectRoot.resolve("frontend/public/data/countries.geojson"), data.resolve("countries.geojson"))
    val server = Api.start(Settings(root = root), "127.0.0.1", 0, new ReadRepository(Seq.empty), () => now, initialize = false)
    try {
      val response = call(server, "/data/countries.geojson")
      assertEquals(response.status, 200)
      assertEquals(response.value("type").str, "FeatureCollection")
      assert(response.value("features").arr.nonEmpty)
      assertEquals(response.raw.body().length.toLong, Files.size(projectRoot.resolve("frontend/public/data/countries.geojson")))
    } finally {
      server.close()
      val paths = Files.walk(root)
      try paths.iterator().asScala.toSeq.sortBy(_.getNameCount).reverse.foreach(Files.delete(_)) finally paths.close()
    }
  }

  test("optional captured fixed-clock Python API parity across the real catalogue") {
    val candidates = Seq(Paths.get(".runtime/scala-migration/api-parity.json"), Paths.get("../.runtime/scala-migration/api-parity.json"))
    candidates.find(Files.isRegularFile(_)).foreach { path =>
      val fixture = ujson.read(Files.readAllBytes(path))
      val records = fixture("records").arr.toSeq.map(Domain.scholarship)
      val fixedClock = fixture.obj.get("clock").orElse(fixture.obj.get("now")).map(v => Instant.parse(v.str)).getOrElse(Instant.parse("2026-11-29T12:00:00Z"))
      val repo = new ReadRepository(records)
      val root = Files.createTempDirectory("scholarship-api-parity-")
      val server = Api.start(Settings(root = root), "127.0.0.1", 0, repo, () => fixedClock, initialize = false)
      // JSON date spellings are equivalent at this boundary (Z and +00:00).
      def normalized(value: Value): Value = value match {
        case obj: Obj => Obj.from(obj.obj.toSeq.map { case (key, item) => key -> normalized(item) })
        case arr: Arr => Arr.from(arr.arr.map(normalized))
        case ujson.Str(s) if s.matches("\\d{4}-\\d{2}-\\d{2}T.*(?:Z|[+-]\\d{2}:\\d{2})") =>
          try ujson.Str(Instant.parse(s).toString) catch { case _: Exception => value }
        case _ => value
      }
      try fixture("cases").arr.foreach { item =>
        val body = item.obj.get("body").filter(_ != ujson.Null).map(ujson.write(_))
        val actual = call(server, item("path").str, body, item("method").str)
        assertEquals(actual.status, item("status").num.toInt, item("path").str)
        assertEquals(normalized(actual.value), normalized(item("expected")), item("path").str)
      } finally { server.close(); Files.delete(root) }
    }
  }
}
