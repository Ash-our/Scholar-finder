package scholarshipmap

import com.sun.net.httpserver.HttpExchange
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.util.Locale
import java.util.zip.GZIPOutputStream
import scholarshipmap.Api.Failure
import ujson.Value

private[scholarshipmap] object ApiResponses {
  def static(exchange: HttpExchange, path: String, config: Settings): Unit = {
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

  def json(exchange: HttpExchange, status: Int, value: Value): Unit = send(exchange, status, ujson.write(value).getBytes(UTF_8), "application/json; charset=utf-8")
  def vary(exchange: HttpExchange, name: String): Unit = {
    val headers = exchange.getResponseHeaders
    val current = Option(headers.getFirst("Vary")).getOrElse("").split(",").map(_.trim).filter(_.nonEmpty).toSeq
    headers.set("Vary", (current :+ name).distinct.mkString(", "))
  }
  def send(exchange: HttpExchange, status: Int, raw: Array[Byte], contentType: String): Unit = {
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
}
