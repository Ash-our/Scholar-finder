package scholarshipmap

import com.mongodb.MongoException
import com.sun.net.httpserver.{HttpExchange, HttpHandler, HttpServer}
import java.net.InetSocketAddress
import java.time.{Instant, OffsetDateTime}
import java.util.Locale
import java.util.concurrent.{CountDownLatch, ExecutorService, Executors, ThreadFactory}
import scala.util.control.NonFatal
import scholarshipmap.MongoRepository.ActivityCursor
import ujson.{Arr, Obj, Value}

object Api {
  /** Repository boundary used by the HTTP contract tests; production uses the real Mongo repository. */
  trait Repository {
    def ping(): Boolean
    def ensureIndexes(): Unit = ()
    def backfillTimestamps(): Int = 0
    def records(query: Obj): Seq[Obj]
    def get(key: String): Option[Obj]
    def approvedPairs: Seq[DuplicateReviews.Approval] = DuplicateReviews.published
    def sourceStatus(): Seq[Obj] = Seq.empty
    def streamStatus(): Value = ujson.Null
    def collectionSchedule(): Value = ujson.Null
    def recentEvents(limit: Int, before: Option[ActivityCursor]): Seq[Obj] = Seq.empty
    def duplicateReviews(input: Value, at: Instant): Obj = throw Failure(404, "المراجعة غير متاحة")
    def insights(): Option[Obj] = None
    def insightRecords(query: Obj, runId: String): Seq[Obj] = Seq.empty
  }
  private[scholarshipmap] final class MongoApi(repo: MongoRepository) extends Repository {
    override def ping(): Boolean = repo.ping()
    override def ensureIndexes(): Unit = repo.ensureIndexes()
    override def backfillTimestamps(): Int = repo.backfillTimestamps()
    override def records(query: Obj): Seq[Obj] = repo.records(query)
    override def get(key: String): Option[Obj] = repo.get(key)
    override def approvedPairs: Seq[DuplicateReviews.Approval] = DuplicateReviews.approvals(repo)
    override def sourceStatus(): Seq[Obj] = repo.sourceStatus()
    override def streamStatus(): Value = repo.streamStatus()
    override def collectionSchedule(): Value = repo.collectionSchedule()
    override def recentEvents(limit: Int, before: Option[ActivityCursor]): Seq[Obj] = repo.recentEvents(limit, before)
    override def duplicateReviews(input: Value, at: Instant): Obj = {
      if (input != Obj("action" -> "list")) DuplicateReviews.save(repo, input, at)
      DuplicateReviews.queue(repo)
    }
    override def insights(): Option[Obj] = repo.insights()
    override def insightRecords(query: Obj, runId: String): Seq[Obj] = repo.insightRecords(query, runId)
  }

  final case class Filters(q: String = "", country: String = "", degree: String = "", field: String = "", funding: String = "",
                           placement: String = "", bbox: String = "", status: String = "discover", sort: String = "deadline",
                           offset: Int = 0, limit: Int = 30)
  private[scholarshipmap] final case class Failure(status: Int, detail: String) extends RuntimeException(detail)
  private val databaseError = "قاعدة البيانات غير متاحة حاليًا، حاول لاحقًا"
  private val localStopRoute = "/api/local/stop"
  private val localReviewRoute = "/api/local/duplicate-reviews"
  private val localRoutes = Set(localStopRoute, localReviewRoute)

  final class Running private[Api](val server: HttpServer, executor: ExecutorService) extends AutoCloseable {
    def port: Int = server.getAddress.getPort
    override def close(): Unit = { server.stop(0); executor.shutdownNow(); () }
  }

  def serve(config: Settings, host: String, port: Int): Unit = {
    val repo = new MongoRepository(config)
    val stopped = new CountDownLatch(1)
    val running = start(config, host, port, new MongoApi(repo))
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

  private[scholarshipmap] def text(record: Obj, key: String): String = record.obj.get(key).filter(_ != ujson.Null).map(_.str).getOrElse("")
  private[scholarshipmap] def instant(value: String): Instant = try Instant.parse(value) catch { case _: java.time.format.DateTimeParseException => OffsetDateTime.parse(value).toInstant }
  private[scholarshipmap] def iso(now: Instant): String = now.toString.replace("Z", "+00:00")

  def parseFilters(query: Map[String, String]): Filters = ApiRequests.parseFilters(query)

  private final class Service(config: Settings, repo: Repository, clock: () => Instant, localShutdown: Option[LocalShutdown]) {
    import ApiRequests.{activityCursor, profile, query, readActivityCursor}
    import ApiResponses.{json, send, static, vary}

    private val allowedOrigins = config.corsOrigins.split(",").map(_.trim).filter(_.nonEmpty).toSet
    private val profileRoutes = Set("/api/scholarships", "/api/map", "/api/insights")
    private val getRoutes = profileRoutes ++ Set("/api/health", "/api/meta", "/api/sources", "/api/stream/activity")
    private val catalogue = new CatalogueApi(repo, clock)
    import catalogue.{insights, response}

    private def route(exchange: HttpExchange): Unit = {
      val method = exchange.getRequestMethod
      val path = exchange.getRequestURI.getPath
      if (path.length > 2048) throw Failure(414, "مسار الطلب أطول من الحد المسموح")
      if (path.indexOf('\\') >= 0 || path.indexOf(0.toChar) >= 0 || path.split("/", -1).exists(p => p == ".." || p == ".")) throw Failure(404, "الصفحة غير موجودة")
      if (path == localStopRoute) { stopLocal(exchange); return }
      if (path == localReviewRoute) {
        requireLocalPost(exchange, "review")
        json(exchange, 200, repo.duplicateReviews(ApiRequests.jsonBody(exchange), clock()))
        return
      }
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
      if (!path.startsWith("/api/") && path != "/api") { static(exchange, path, config); return }
      val detail = path.startsWith("/api/scholarships/") && path.stripPrefix("/api/scholarships/").nonEmpty && !path.stripPrefix("/api/scholarships/").contains("/")
      if (!getRoutes(path) && !detail) throw Failure(404, "المسار غير موجود")
      if (method != "GET" && !(method == "POST" && profileRoutes(path))) {
        exchange.getResponseHeaders.set("Allow", if (profileRoutes(path)) "GET, POST" else "GET")
        throw Failure(405, "طريقة الطلب غير مسموحة")
      }
      val params = query(exchange)
      lazy val student = if (method == "POST") Some(profile(exchange)) else None
      val result: Value = path match {
        case "/api/health" =>
          if (!repo.ping()) throw Failure(503, databaseError)
          Obj("status" -> "ok", "application" -> "scholarship-map", "implementation" -> "Scala", "storage" -> "mongodb", "database" -> config.mongoDatabase)
        case "/api/meta" => Obj("mode" -> (if (config.mongoDatabase.endsWith("_demo")) "replay" else "live"), "countries" -> SourceRegister.countries,
          "fields" -> Arr.from(SourceRegister.fields), "degrees" -> Arr.from(SourceRegister.degrees), "local_stop_available" -> localShutdown.nonEmpty)
        case "/api/scholarships" => response(parseFilters(params), student, originals = params.get("view").contains("listings"))
        case "/api/map" => response(parseFilters(params), student)("map")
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
        case "/api/insights" => insights(parseFilters(params), student)
        case _ => catalogue.detail(path.stripPrefix("/api/scholarships/")).getOrElse(throw Failure(404, "المنحة غير موجودة"))
      }
      json(exchange, 200, result)
    }

    private def requireLocalPost(exchange: HttpExchange, action: String): Unit = {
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
      if (!local.getAddress.isLoopbackAddress || !remote.getAddress.isLoopbackAddress || !validHost || !singleHeader("X-ScholarFinder-Action").contains(action)) {
        throw Failure(403, "هذا الإجراء متاح من صفحة التطبيق المحلية فقط")
      }
    }

    private def stopLocal(exchange: HttpExchange): Unit = {
      requireLocalPost(exchange, "stop")
      val shutdown = localShutdown.getOrElse(throw Failure(404, "الإيقاف غير متاح من هذه النسخة"))
      shutdown.requestStop(exchange.getLocalAddress.getPort) { result =>
        result("status") = "stopping"
        json(exchange, 202, result)
        exchange.close()
      }
    }

    def handle(exchange: HttpExchange): Unit = {
      if (!localRoutes(exchange.getRequestURI.getPath)) {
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
