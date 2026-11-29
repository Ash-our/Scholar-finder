package scholarshipmap

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.time.Duration
import java.util.Locale
import scala.util.Try
import ujson.{Arr, Obj, Value}

/** Optional reproducible refresh of the bundled Natural Earth reference geometry. */
object Boundaries {
  private val url = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/ne_50m_admin_0_countries.geojson"
  private def simplify(points: Seq[Value]): Seq[Value] = {
    def distance(p: Value, a: Value, b: Value): Double = {
      val dx = b(0).num - a(0).num; val dy = b(1).num - a(1).num
      val t = if (dx == 0 && dy == 0) 0.0 else math.max(0.0, math.min(1.0, ((p(0).num - a(0).num) * dx + (p(1).num - a(1).num) * dy) / (dx * dx + dy * dy)))
      math.pow(p(0).num - a(0).num - t * dx, 2) + math.pow(p(1).num - a(1).num - t * dy, 2)
    }
    def dp(ps: Seq[Value]): Seq[Value] = {
      if (ps.size <= 2) ps
      else {
        val index = (1 until ps.size - 1).maxBy(i => distance(ps(i), ps.head, ps.last))
        if (distance(ps(index), ps.head, ps.last) <= 0.025 * 0.025) Seq(ps.head, ps.last)
        else dp(ps.take(index + 1)).dropRight(1) ++ dp(ps.drop(index))
      }
    }
    val reduced = dp(points)
    if (reduced.size >= 4) reduced else points
  }
  private def round(value: Value): Value = value match {
    case a: Arr => Arr.from(a.value.map(round))
    case ujson.Num(n) => ujson.Num(BigDecimal(n).setScale(4, BigDecimal.RoundingMode.HALF_EVEN).toDouble)
    case other => other
  }
  def refresh(config: Settings): Value = {
    val response = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build().send(
      HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
    require(response.statusCode() == 200, s"Natural Earth HTTP ${response.statusCode()}")
    val provenance = config.root.resolve("data/country-boundaries-provenance.json")
    val raw = response.body()
    val rawHash = SparkRuntime.sha256(raw)
    if (Files.isRegularFile(provenance)) {
      val previous = ujson.read(Files.readString(provenance, UTF_8))
      require(previous.obj.get("source_sha256").exists(_.str == rawHash), "Pinned Natural Earth source hash changed; review before replacing boundaries")
    }
    val valid = Locale.getISOCountries.toSet
    val alpha3 = valid.flatMap(code => Try(new Locale.Builder().setRegion(code).build().getISO3Country -> code).toOption).toMap
    val features = ujson.read(new String(raw, UTF_8))("features").arr.map { feature =>
      val props = feature("properties")
      def text(key: String): String = props.obj.get(key).collect { case ujson.Str(s) => s }.getOrElse("")
      val code = Seq(text("ISO_A2_EH"), text("ISO_A2")).find(valid).orElse(alpha3.get(text("ADM0_A3")))
      val geometry = feature("geometry")
      val coordinates = if (geometry("type").str == "Polygon") Arr.from(geometry("coordinates").arr.map(r => Arr.from(simplify(r.arr.toSeq))))
        else Arr.from(geometry("coordinates").arr.map(p => Arr.from(p.arr.map(r => Arr.from(simplify(r.arr.toSeq))))))
      Obj("type" -> "Feature", "properties" -> Obj("iso_a2" -> code.map(ujson.Str(_)).getOrElse(ujson.Null), "name" -> text("ADMIN")),
        "geometry" -> Obj("type" -> geometry("type"), "coordinates" -> round(coordinates)))
    }
    val payload = ujson.write(Obj("type" -> "FeatureCollection", "features" -> Arr.from(features)))
    val output = config.root.resolve("frontend/public/data/countries.geojson")
    Files.createDirectories(output.getParent)
    Files.writeString(output, payload, UTF_8)
    val report = Obj("source_url" -> url, "source_sha256" -> rawHash, "asset_sha256" -> SparkRuntime.sha256(payload), "features" -> features.size,
      "license" -> "Public domain", "terms_url" -> "https://www.naturalearthdata.com/about/terms-of-use/",
      "note" -> "Reference boundaries simplified with Douglas-Peucker tolerance0.025 degrees and rounded to4 decimals; not a legal or political boundary authority. Tiny rings retained when simplification would collapse them.")
    Files.writeString(provenance, ujson.write(report, indent = 2) + "\n", UTF_8)
    report
  }
}
