package scholarshipmap.collectors

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import scala.collection.mutable
import scala.util.control.NonFatal

trait PageClient extends AutoCloseable { def get(url: String): String; override def close(): Unit = () }

/** Allowlisted public HTTPS collection with robots policies, pacing and bounded redirects. */
final class PublicClient(hosts: Seq[String], initialDelay: Double = 1.0) extends PageClient {
  import PublicClient._
  private val allowed = hosts.map(_.toLowerCase(java.util.Locale.ROOT)).toSet
  private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(25)).followRedirects(HttpClient.Redirect.NEVER).build()
  private val last = mutable.Map.empty[String, Long]
  private val rateLimited = mutable.Set.empty[String]
  private val robots = mutable.Map.empty[String, Robots]
  private var delay = initialDelay.max(0)
  private def uri(url: String): URI = {
    val parsed = PublicClient.requestUri(url)
    require(parsed.getScheme == "https" && parsed.getHost != null && parsed.getUserInfo == null && allowed(parsed.getHost.toLowerCase(java.util.Locale.ROOT)), "Collection URL is outside the configured public source")
    parsed
  }
  private def request(target: URI): HttpResponse[String] = {
    val host = target.getHost.toLowerCase(java.util.Locale.ROOT)
    if (rateLimited(host)) throw new RateLimited(target.toString)
    val elapsed = (System.nanoTime() - last.getOrElse(target.getHost, 0L)).toDouble / 1e9
    val sleep = ((delay - elapsed).max(0) * 1000).toLong
    if (sleep > 0) Thread.sleep(sleep)
    last(target.getHost) = System.nanoTime()
    val response = http.send(HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(25)).header("User-Agent", UserAgent).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
    val stream = response.body()
    // Stop contacting this host for the rest of this collector run, including redirects.
    if (response.statusCode() == 429) {
      rateLimited += host
      stream.close()
      throw new RateLimited(target.toString)
    }
    val bytes = try stream.readNBytes(3000001) finally stream.close()
    require(bytes.length <= 3000000, "Source page exceeds the collection size limit")
    new HttpResponse[String] {
      def statusCode(): Int = response.statusCode(); def request(): HttpRequest = response.request(); def previousResponse(): java.util.Optional[HttpResponse[String]] = java.util.Optional.empty()
      def headers(): java.net.http.HttpHeaders = response.headers(); def body(): String = new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
      def sslSession(): java.util.Optional[javax.net.ssl.SSLSession] = response.sslSession(); def uri(): URI = response.uri(); def version(): HttpClient.Version = response.version()
    }
  }
  private def fetch(url: String, applyRobots: Boolean): HttpResponse[String] = {
    var target = uri(url)
    for (_ <- 0 until 5) {
      if (applyRobots) {
        val origin = "https://" + target.getRawAuthority
        val policy = robots.getOrElseUpdate(origin, {
          val response = fetch(origin + "/robots.txt", applyRobots = false)
          require(Set(200, 404)(response.statusCode()), s"Robots HTTP ${response.statusCode()}")
          val parsed = Robots.parse(if (response.statusCode() == 200) response.body() else "")
          delay = delay.max(parsed.delay)
          parsed
        })
        require(policy.allows(Option(target.getRawPath).filter(_.nonEmpty).getOrElse("/") + Option(target.getRawQuery).map("?" + _).getOrElse("")), "The source's robots policy disallows this path")
      }
      val response = request(target)
      if (Set(301, 302, 303, 307, 308)(response.statusCode())) {
        val location = response.headers().firstValue("location")
        require(location.isPresent, "Source redirect has no location")
        val next = target.resolve(location.get())
        target = if (!applyRobots && bardRobotsRedirect(target, next)) next else uri(next.toString)
      } else return response
    }
    throw new IllegalArgumentException("Too many source redirects")
  }
  def get(url: String): String = {
    var lastError: Throwable = null
    for (attempt <- 0 until 3) {
      try { val response = fetch(url, applyRobots = true); require(response.statusCode() >= 200 && response.statusCode() < 300, s"Source HTTP ${response.statusCode()} for $url"); return response.body() }
      catch { case error: java.io.IOException => lastError = error; if (attempt < 2) Thread.sleep(1000L << attempt) }
    }
    throw lastError
  }
}

object PublicClient {
  final class RateLimited(url: String) extends IllegalStateException(s"Source HTTP 429 for $url")
  // Berlin sends missing robots.txt requests to Bard’s central 404 page.
  // Only this robots hop is trusted. The response still goes through the normal policy parser.
  private[scholarshipmap] def bardRobotsRedirect(from: URI, to: URI): Boolean =
    from.toString == "https://berlin.bard.edu/robots.txt" && to.toString == "https://www.bard.edu/404/index.php"

  val UserAgent = "ScholarshipMapCourseProject/0.1"
  /** Encode transport-unsafe characters, retaining existing escapes and URL separators.
    * Public record identities keep the source's original spelling (including IEFA quotes).
    */
  def requestUri(url: String): URI = {
    val result = new StringBuilder
    val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#[]@!$&'()*+,;="
    var index = 0
    while (index < url.length) {
      val point = url.codePointAt(index)
      if (point == '%' && index + 2 < url.length && url.substring(index + 1, index + 3).forall(c => Character.digit(c, 16) >= 0)) {
        result.append(url.substring(index, index + 3)); index += 3
      } else {
        if (point < 128 && allowed.indexOf(point.toChar) >= 0) result.append(point.toChar)
        else new String(Character.toChars(point)).getBytes(java.nio.charset.StandardCharsets.UTF_8).foreach(b => result.append(f"%%${b & 0xff}%02X"))
        index += Character.charCount(point)
      }
    }
    URI.create(result.toString)
  }
  final case class Robots(rules: Seq[(Boolean, String)], delay: Double) {
    def allows(path: String): Boolean = {
      val matching = rules.filter { case (_, rule) =>
        val end = if (rule.endsWith("$")) "$" else ".*"
        val body = rule.stripSuffix("$").split("\\*", -1).map(java.util.regex.Pattern.quote).mkString(".*")
        path.matches(body + end)
      }
      matching.sortBy { case (allow, rule) => (-rule.replace("*", "").stripSuffix("$").length, if (allow) 0 else 1) }.headOption.forall(_._1)
    }
  }
  object Robots {
    def parse(text: String): Robots = {
      val groups = mutable.ArrayBuffer.empty[(Seq[String], Seq[(Boolean, String)], Double)]
      var agents = Vector.empty[String]; var rules = Vector.empty[(Boolean, String)]; var crawl = 0.0; var directives = false
      def finish(): Unit = { if (agents.nonEmpty) groups += ((agents, rules, crawl)); agents = Vector.empty; rules = Vector.empty; crawl = 0; directives = false }
      text.linesIterator.foreach { line =>
        val parts = line.takeWhile(_ != '#').split(":", 2)
        if (parts.length == 2) {
          val key = parts(0).trim.toLowerCase(java.util.Locale.ROOT); val value = parts(1).trim
          if (key == "user-agent") { if (directives) finish(); agents :+= value.toLowerCase(java.util.Locale.ROOT) }
          else if (agents.nonEmpty) { directives = true; key match {
            case "allow" if value.nonEmpty => rules :+= ((true, value))
            case "disallow" if value.nonEmpty => rules :+= ((false, value))
            case "crawl-delay" => crawl = scala.util.Try(value.toDouble).getOrElse(0.0).max(0)
            case _ => ()
          } }
        }
      }
      finish()
      val selected = groups.filter(_._1.exists(a => a != "*" && UserAgent.toLowerCase(java.util.Locale.ROOT).contains(a)))
      val relevant = if (selected.nonEmpty) selected else groups.filter(_._1.contains("*"))
      Robots(relevant.flatMap(_._2).toSeq, relevant.map(_._3).foldLeft(0.0)(_.max(_)))
    }
  }
}
