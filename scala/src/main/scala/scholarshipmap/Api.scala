package scholarshipmap

import com.mongodb.MongoException
import com.sun.net.httpserver.{HttpExchange, HttpHandler, HttpServer}
import java.io.ByteArrayOutputStream
import java.net.{InetSocketAddress, URLDecoder}
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.time.{Instant, OffsetDateTime}
import java.util.{Base64, Locale}
import java.util.concurrent.{CountDownLatch, ExecutorService, Executors, ThreadFactory}
import java.util.zip.GZIPOutputStream
import scala.collection.mutable
import scala.util.control.NonFatal
import scholarshipmap.MongoRepository.ActivityCursor
import ujson.{Arr, Obj, Value}

object Api {
  /** Read boundary used by the HTTP contract tests; production uses the real Mongo repository. */
  trait Repository {
    def ping(): Boolean
    def ensureIndexes(): Unit = ()
    def backfillTimestamps(): Int = 0
    def records(query: Obj): Seq[Obj]
    def get(key: String): Option[Obj]
    def sourceStatus(): Seq[Obj] = Seq.empty
    def streamStatus(): Value = ujson.Null
    def collectionSchedule(): Value = ujson.Null
    def recentEvents(limit: Int, before: Option[ActivityCursor]): Seq[Obj] = Seq.empty
    def insights(): Option[Obj] = None
    def insightRecords(query: Obj, runId: String): Seq[Obj] = Seq.empty
  }
  private final class MongoReads(repo: MongoRepository) extends Repository {
    override def ping(): Boolean = repo.ping()
    override def ensureIndexes(): Unit = repo.ensureIndexes()
    override def backfillTimestamps(): Int = repo.backfillTimestamps()
    override def records(query: Obj): Seq[Obj] = repo.records(query)
    override def get(key: String): Option[Obj] = repo.get(key)
    override def sourceStatus(): Seq[Obj] = repo.sourceStatus()
    override def streamStatus(): Value = repo.streamStatus()
    override def collectionSchedule(): Value = repo.collectionSchedule()
    override def recentEvents(limit: Int, before: Option[ActivityCursor]): Seq[Obj] = repo.recentEvents(limit, before)
    override def insights(): Option[Obj] = repo.insights()
    override def insightRecords(query: Obj, runId: String): Seq[Obj] = repo.insightRecords(query, runId)
  }

  final case class Filters(q: String = "", country: String = "", degree: String = "", field: String = "", funding: String = "",
                           placement: String = "", bbox: String = "", status: String = "discover", sort: String = "deadline",
                           offset: Int = 0, limit: Int = 30)
  private final case class Failure(status: Int, detail: String) extends RuntimeException(detail)
  private val databaseError = "قاعدة البيانات غير متاحة حاليًا، حاول لاحقًا"
  private val maxBodyBytes = 65536
  private val localStopRoute = "/api/local/stop"

  final class Running private[Api](val server: HttpServer, executor: ExecutorService) extends AutoCloseable {
    def port: Int = server.getAddress.getPort
    override def close(): Unit = { server.stop(0); executor.shutdownNow(); () }
  }

  def serve(config: Settings, host: String, port: Int): Unit = {
    val repo = new MongoRepository(config)
    val stopped = new CountDownLatch(1)
    val running = start(config, host, port, new MongoReads(repo))
    val hook = new Thread(() => { running.close(); repo.close(); stopped.countDown() }, "scholarship-api-shutdown")
    Runtime.getRuntime.addShutdownHook(hook)
    try stopped.await()
    finally { running.close(); repo.close() }
  }

  def start(config: Settings, host: String, port: Int, repository: Repository, clock: () => Instant = () => Instant.now(),
            initialize: Boolean = true): Running = {
    if (initialize) {
      try { repository.ensureIndexes(); repository.backfillTimestamps() }
      catch { case _: MongoException => () } // Keep health and useful 503 responses available during database outages.
    }
    val server = HttpServer.create(new InetSocketAddress(host, port), 128)
    val executor = Executors.newFixedThreadPool(math.max(4, math.min(32, Runtime.getRuntime.availableProcessors() * 2)), new ThreadFactory {
      private val counter = new java.util.concurrent.atomic.AtomicInteger()
      override def newThread(runnable: Runnable): Thread = {
        val thread = new Thread(runnable, s"scholarship-api-${counter.incrementAndGet()}")
        thread.setDaemon(true)
        thread
      }
    })
    val service = new Service(config, repository, clock, LocalShutdown.forServer(config.root, server.getAddress.getAddress.getHostAddress))
    server.createContext("/", new HttpHandler { override def handle(exchange: HttpExchange): Unit = service.handle(exchange) })
    server.setExecutor(executor)
    server.start()
    new Running(server, executor)
  }

  private def strings(record: Obj, key: String): Seq[String] = record.obj.get(key).map(_.arr.toSeq.map(_.str)).getOrElse(Seq.empty)
  private def text(record: Obj, key: String): String = record.obj.get(key).filter(_ != ujson.Null).map(_.str).getOrElse("")
  private def identity(record: Obj): Boolean = record.obj.get("identity_resolved").exists(_.bool)
  private def places(record: Obj): Seq[Obj] = record.obj.get("placements").map(_.arr.toSeq.map(_.asInstanceOf[Obj])).getOrElse(Seq.empty)
  private def instant(value: String): Instant = try Instant.parse(value) catch { case _: java.time.format.DateTimeParseException => OffsetDateTime.parse(value).toInstant }
  private def iso(now: Instant): String = now.toString.replace("Z", "+00:00")

  private def readActivityCursor(token: String): ActivityCursor = {
    def invalid = Failure(422, "مؤشر صفحة الأحداث غير صالح")
    if (token.length > 1024 || !token.matches("[A-Za-z0-9_-]+")) throw invalid
    val decoded = try UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getUrlDecoder.decode(token))).toString
    catch { case NonFatal(_) => throw invalid }
    val parts = decoded.split(":", 2)
    if (parts.length != 2 || parts(1).isEmpty || parts(1).codePointCount(0, parts(1).length) > 128) throw invalid
    val milliseconds = parts(0).toLongOption.getOrElse(throw invalid)
    ActivityCursor(Instant.ofEpochMilli(milliseconds), parts(1))
  }

  private def activityCursor(event: Obj): String = {
    val processedAt = instant(event("processed_at").str).toEpochMilli
    Base64.getUrlEncoder.withoutPadding().encodeToString(s"$processedAt:${event("event_id").str}".getBytes(UTF_8))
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
  private def inBounds(place: Obj, bbox: String): Boolean = {
    if (bbox.isEmpty) true
    else {
      val Seq(west, south, east, north) = bounds(bbox): @unchecked
      val lat = place("lat").num
      val lon = place("lon").num
      south <= lat && lat <= north && (if (west <= east) west <= lon && lon <= east else lon >= west || lon <= east)
    }
  }

  private final class Service(config: Settings, repo: Repository, clock: () => Instant, localShutdown: Option[LocalShutdown]) {
    private val allowedOrigins = config.corsOrigins.split(",").map(_.trim).filter(_.nonEmpty).toSet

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

    private def response(filters: Filters, profile: Option[Obj]): Obj = {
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

    private def insights(filters: Filters, profile: Option[Obj]): Obj = {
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

    private def query(exchange: HttpExchange): Map[String, String] = {
      val raw = Option(exchange.getRequestURI.getRawQuery).getOrElse("")
      if (raw.length > 8192) throw Failure(414, "رابط الطلب أطول من الحد المسموح")
      val parts = if (raw.isEmpty) Seq.empty else raw.split("&", -1).toSeq
      if (parts.size > 64) throw Failure(422, "عدد المرشحات يتجاوز الحد المسموح")
      try parts.map { part =>
        val pair = part.split("=", 2)
        URLDecoder.decode(pair(0), UTF_8) -> URLDecoder.decode(if (pair.length == 2) pair(1) else "", UTF_8)
      }.toMap catch { case _: IllegalArgumentException => throw Failure(422, "ترميز المرشحات غير صالح") }
    }

    private def profile(exchange: HttpExchange): Obj = {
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
      val value = try ujson.read(decoded) catch { case NonFatal(_) => throw Failure(422, "بيانات JSON غير صالحة") }
      try Domain.profile(value) catch {
        case error: IllegalArgumentException =>
          val message = Option(error.getMessage).filter(_.exists(c => c >= '\u0600' && c <= '\u06ff')).getOrElse("بيانات الملف الشخصي غير صالحة")
          throw Failure(422, message)
      }
    }

    private def route(exchange: HttpExchange): Unit = {
      val method = exchange.getRequestMethod
      val path = exchange.getRequestURI.getPath
      if (path.length > 2048) throw Failure(414, "مسار الطلب أطول من الحد المسموح")
      if (path.indexOf('\\') >= 0 || path.indexOf(0.toChar) >= 0 || path.split("/", -1).exists(p => p == ".." || p == ".")) throw Failure(404, "الصفحة غير موجودة")
      if (path == localStopRoute) { stopLocal(exchange); return }
      if (method == "OPTIONS") {
        val requestedMethod = Option(exchange.getRequestHeaders.getFirst("Access-Control-Request-Method")).getOrElse("GET")
        val requestedHeaders = Option(exchange.getRequestHeaders.getFirst("Access-Control-Request-Headers")).getOrElse("").split(",").map(_.trim.toLowerCase(Locale.ROOT)).filter(_.nonEmpty)
        val origin = Option(exchange.getRequestHeaders.getFirst("Origin"))
        if (!Set("GET", "POST")(requestedMethod) || !requestedHeaders.forall(Set("content-type", "x-pinggy-no-screen", "accept")) || origin.exists(o => !allowedOrigins("*") && !allowedOrigins(o))) throw Failure(400, "طلب الوصول من هذا الموقع غير مسموح")
        exchange.getResponseHeaders.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        exchange.getResponseHeaders.set("Access-Control-Allow-Headers", "Content-Type, X-Pinggy-No-Screen, Accept")
        exchange.getResponseHeaders.set("Access-Control-Max-Age", "600")
        send(exchange, 204, Array.emptyByteArray, "application/json; charset=utf-8")
        return
      }
      if (!path.startsWith("/api/") && path != "/api") { static(exchange, path); return }
      val getRoutes = Set("/api/health", "/api/meta", "/api/scholarships", "/api/map", "/api/sources", "/api/stream/activity", "/api/insights")
      val postRoutes = Set("/api/map", "/api/recommendations", "/api/personalized-insights")
      val detail = path.startsWith("/api/scholarships/") && path.stripPrefix("/api/scholarships/").nonEmpty && !path.stripPrefix("/api/scholarships/").contains("/")
      if (!getRoutes(path) && !postRoutes(path) && !detail) throw Failure(404, "المسار غير موجود")
      if (!(method == "GET" && (getRoutes(path) || detail)) && !(method == "POST" && postRoutes(path))) {
        exchange.getResponseHeaders.set("Allow", (if (getRoutes(path) || detail) Seq("GET") else Seq.empty).++(if (postRoutes(path)) Seq("POST") else Seq.empty).mkString(", "))
        throw Failure(405, "طريقة الطلب غير مسموحة")
      }
      val params = query(exchange)
      val result: Value = path match {
        case "/api/health" =>
          if (!repo.ping()) throw Failure(503, databaseError)
          Obj("status" -> "ok", "application" -> "scholarship-map", "implementation" -> "Scala", "storage" -> "mongodb", "database" -> config.mongoDatabase)
        case "/api/meta" => Obj("mode" -> (if (config.mongoDatabase.endsWith("_demo")) "replay" else "live"), "countries" -> SourceRegister.countries,
          "fields" -> Arr.from(SourceRegister.fields), "degrees" -> Arr.from(SourceRegister.degrees), "local_stop_available" -> localShutdown.nonEmpty)
        case "/api/scholarships" => response(parseFilters(params), None)
        case "/api/map" => response(parseFilters(params), if (method == "POST") Some(profile(exchange)) else None)("map")
        case "/api/recommendations" => response(parseFilters(params), Some(profile(exchange)))
        case "/api/sources" =>
          val runs = repo.sourceStatus().map(run => text(run, "source_id") -> run).toMap
          val sources = SourceRegister.sources.map { source =>
            val result = Obj.from(source.obj.toSeq)
            result("last_run") = runs.getOrElse(text(source, "id"), ujson.Null)
            result
          }
          Obj("sources" -> Arr.from(sources), "streaming" -> repo.streamStatus(), "schedule" -> repo.collectionSchedule())
        case "/api/stream/activity" =>
          val limit = parseFilters(Map("limit" -> params.getOrElse("limit", "30"))).limit
          val events = repo.recentEvents(limit + 1, params.get("cursor").map(readActivityCursor))
          val page = events.take(limit)
          val next = if (events.size > limit) ujson.Str(activityCursor(page.last)) else ujson.Null
          exchange.getResponseHeaders.set("Cache-Control", "no-store")
          Obj("events" -> Arr.from(page), "next_cursor" -> next, "streaming" -> repo.streamStatus(), "schedule" -> repo.collectionSchedule(), "generated_at" -> iso(clock()))
        case "/api/insights" => insights(parseFilters(params), None)
        case "/api/personalized-insights" => insights(parseFilters(params), Some(profile(exchange)))
        case _ => repo.get(path.stripPrefix("/api/scholarships/")).map(Catalog.publicRecord(_, clock())).getOrElse(throw Failure(404, "المنحة غير موجودة"))
      }
      json(exchange, 200, result)
    }

    private def stopLocal(exchange: HttpExchange): Unit = {
      exchange.getResponseHeaders.set("Cache-Control", "no-store")
      if (exchange.getRequestMethod != "POST") {
        exchange.getResponseHeaders.set("Allow", "POST")
        throw Failure(405, "طريقة الطلب غير مسموحة")
      }

      val headers = exchange.getRequestHeaders
      def singleHeader(name: String): Option[String] = Option(headers.get(name)).filter(_.size() == 1).map(_.get(0))
      val local = exchange.getLocalAddress
      val remote = exchange.getRemoteAddress
      val loopbackHosts = Set("127.0.0.1", "localhost", "[::1]")
      val validHost = singleHeader("Host").map(_.toLowerCase(Locale.ROOT)).exists { host =>
        val defaultPort = local.getPort == 80 && loopbackHosts(host)
        (defaultPort || loopbackHosts.exists(name => host == s"$name:${local.getPort}")) && singleHeader("Origin").contains(s"http://$host")
      }
      if (!local.getAddress.isLoopbackAddress || !remote.getAddress.isLoopbackAddress || !validHost || !singleHeader("X-ScholarFinder-Action").contains("stop")) {
        throw Failure(403, "يمكن إيقاف التطبيق من صفحته المحلية فقط")
      }
      val shutdown = localShutdown.getOrElse(throw Failure(404, "الإيقاف غير متاح من هذه النسخة"))
      shutdown.requestStop(local.getPort) { result =>
        result("status") = "stopping"
        json(exchange, 202, result)
        exchange.close()
      }
    }

    private def static(exchange: HttpExchange, path: String): Unit = {
      if (!Set("GET", "HEAD")(exchange.getRequestMethod)) {
        exchange.getResponseHeaders.set("Allow", "GET, HEAD")
        throw Failure(405, "طريقة الطلب غير مسموحة")
      }
      // Vite copies frontend/public/data into frontend/dist/data. Serve the same
      // built tree as the website so the tracked GeoJSON is available in production.
      val base = config.root.resolve("frontend").resolve("dist")
      val relative = if (path == "/live" || path == "/live/") "index.html" else path.stripPrefix("/")
      if (relative.split("/", -1).exists(_.startsWith("."))) throw Failure(404, "الصفحة غير موجودة")
      if (!Files.isDirectory(base)) throw Failure(404, "الصفحة غير موجودة")
      val root = base.toRealPath()
      var candidate = root.resolve(relative).normalize()
      if (!candidate.startsWith(root)) throw Failure(404, "الصفحة غير موجودة")
      if (Files.isDirectory(candidate)) candidate = candidate.resolve("index.html")
      if (!Files.isRegularFile(candidate) || !candidate.toRealPath().startsWith(root)) throw Failure(404, "الصفحة غير موجودة")
      val extension = candidate.getFileName.toString.toLowerCase(Locale.ROOT).split("\\.").last
      val contentType = Map("html" -> "text/html; charset=utf-8", "js" -> "text/javascript; charset=utf-8", "css" -> "text/css; charset=utf-8",
        "json" -> "application/json; charset=utf-8", "geojson" -> "application/geo+json; charset=utf-8", "svg" -> "image/svg+xml", "png" -> "image/png",
        "jpg" -> "image/jpeg", "jpeg" -> "image/jpeg", "webp" -> "image/webp", "ico" -> "image/x-icon", "woff" -> "font/woff", "woff2" -> "font/woff2",
        "map" -> "application/json; charset=utf-8").getOrElse(extension, "application/octet-stream")
      send(exchange, 200, Files.readAllBytes(candidate), contentType)
    }

    private def json(exchange: HttpExchange, status: Int, value: Value): Unit = send(exchange, status, ujson.write(value).getBytes(UTF_8), "application/json; charset=utf-8")
    private def vary(exchange: HttpExchange, name: String): Unit = {
      val headers = exchange.getResponseHeaders
      val current = Option(headers.getFirst("Vary")).getOrElse("").split(",").map(_.trim).filter(_.nonEmpty).toSeq
      headers.set("Vary", (current :+ name).distinct.mkString(", "))
    }
    private def send(exchange: HttpExchange, status: Int, raw: Array[Byte], contentType: String): Unit = {
      val headers = exchange.getResponseHeaders
      headers.set("Content-Type", contentType)
      headers.set("X-Content-Type-Options", "nosniff")
      var bytes = raw
      val accept = Option(exchange.getRequestHeaders.getFirst("Accept-Encoding")).getOrElse("")
      val gzip = accept.split(",").exists { entry =>
        val parts = entry.trim.split(";").map(_.trim)
        parts.headOption.contains("gzip") && !parts.drop(1).exists(p => p.matches("q=0(?:\\.0*)?"))
      }
      if (raw.length >= 800 && gzip) {
        val buffer = new ByteArrayOutputStream()
        val compressed = new GZIPOutputStream(buffer)
        compressed.write(raw)
        compressed.close()
        bytes = buffer.toByteArray
        headers.set("Content-Encoding", "gzip")
        vary(exchange, "Accept-Encoding")
      }
      if (exchange.getRequestMethod == "HEAD") {
        headers.set("Content-Length", bytes.length.toString)
        exchange.sendResponseHeaders(status, -1)
      } else if (status == 204) exchange.sendResponseHeaders(status, -1)
      else {
        exchange.sendResponseHeaders(status, bytes.length.toLong)
        exchange.getResponseBody.write(bytes)
      }
    }

    def handle(exchange: HttpExchange): Unit = {
      if (exchange.getRequestURI.getPath != localStopRoute) {
        Option(exchange.getRequestHeaders.getFirst("Origin")).foreach { origin =>
          if (allowedOrigins("*")) exchange.getResponseHeaders.set("Access-Control-Allow-Origin", "*")
          else if (allowedOrigins(origin)) { exchange.getResponseHeaders.set("Access-Control-Allow-Origin", origin); vary(exchange, "Origin") }
        }
      }
      try route(exchange)
      catch {
        case error: Failure => json(exchange, error.status, Obj("detail" -> error.detail))
        case _: MongoException => json(exchange, 503, Obj("detail" -> databaseError))
        case NonFatal(error) =>
          System.err.println(s"API ${exchange.getRequestMethod} ${exchange.getRequestURI.getPath}: ${error.getClass.getSimpleName}")
          json(exchange, 500, Obj("detail" -> "تعذر إكمال الطلب حاليًا، حاول لاحقًا"))
      } finally exchange.close()
    }
  }
}
