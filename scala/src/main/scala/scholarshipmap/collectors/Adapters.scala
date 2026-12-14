package scholarshipmap.collectors

import java.net.URI
import java.nio.file.{Files, Path}
import java.time.Instant
import org.jsoup.Jsoup
import org.jsoup.nodes.{Document, Element}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal
import scholarshipmap.Domain
import ujson.{Null, Obj}
import Json._
import Normalize._

private[collectors] trait SourceAdapter {
  type OnError = (String, Throwable) => Unit

  protected def soup(html: String): Document = Jsoup.parse(html)
  protected def nodes(element: Element, selector: String): Seq[Element] = element.select(selector).asScala.toSeq
  protected def absolute(base: String, href: String): String = new java.net.URL(new java.net.URL(base), href).toExternalForm
  protected def first(element: Element, selector: String): Option[Element] = Option(element.selectFirst(selector))
  protected def deadlineFields(raw: String): Obj = { val (date, confidence) = parseDeadline(raw); Obj("deadline" -> opt(date), "deadline_text" -> raw, "deadline_confidence" -> confidence) }
  protected def base(id: String, source: String, key: String, title: String, url: String, fetchedAt: Instant): Obj = Obj("id" -> id, "source_id" -> source, "source_record_id" -> key, "title" -> title, "source_url" -> url, "fetched_at" -> fetchedAt.toString)
  protected def attempt[A](url: String, onError: OnError)(body: => A): Option[A] = try Some(body) catch { case NonFatal(error) => onError(url, error); None }
}

object Adapters extends FinderAdapter with IefaAdapter with ScholarPalAdapter with Scholars4devAdapter with AmideastAdapter {
  val defaultSources = Seq("amideast", "scholars4dev", "finder", "official", "scholarpal", "iefa") ++ AwardPages.pages.map(_.id)
  val limits: Map[String, Int] = Map("finder" -> 400, "iefa" -> 80, "scholarpal" -> 150, "official" -> 30, "scholars4dev" -> 20, "amideast" -> 10) ++ AwardPages.pages.map(_.id -> 1)
  def programmes(root: Path): Seq[Obj] = ujson.read(Files.readString(root.resolve("data/official-programmes.json"))).arr.toSeq.map(_.obj).map(Obj.from(_))
  def hosts(source: String, root: Path): Seq[String] = source match {
    case "finder" => Seq("scholarship-finder.fly.dev")
    case "iefa" => Seq("www.iefa.org")
    case "scholarpal" => Seq("scholarpal.io")
    case "scholars4dev" => Seq("www.scholars4dev.com", "scholars4dev.com")
    case "amideast" => Seq("www.amideast.org")
    case "official" => programmes(root).map(p => URI.create(str(p, "source_url")).getHost).distinct
    case id if AwardPages.byId.contains(id) => Seq(URI.create(AwardPages.byId(id).url).getHost)
    case _ => throw new IllegalArgumentException(s"Unknown source: $source")
  }

  def collect(source: String, root: Path, client: PageClient, limit: Int, fetchedAt: Instant, onError: OnError): Seq[Obj] = {
    require(limit > 0, "Source limit must be positive")
    source match {
      case "finder" => collectFinder(client, limit, fetchedAt, onError)
      case "iefa" => collectIefa(client, limit, fetchedAt, onError)
      case "scholarpal" => collectScholarpal(client, limit, fetchedAt, onError)
      case "scholars4dev" => collectScholars4dev(client, limit, fetchedAt, onError)
      case "amideast" => collectAmideast(client, limit, fetchedAt, onError)
      case "official" =>
        val known = Verification.rules(root)
        programmes(root).take(limit).flatMap { seed => attempt(str(seed, "source_url"), onError) {
          val record = copy(seed); record("fetched_at") = fetchedAt.toString
          val validated = Domain.scholarship(record); val rule = known.obj.get(str(record, "id")).getOrElse(throw new IllegalArgumentException("Official programme has no reviewed verification rule"))
          val verified = Verification.fromHtml(validated, rule, client.get(str(record, "source_url")), fetchedAt)
          if (verified("official_verified_at") == Null) onError(str(record, "source_url"), new IllegalArgumentException("Current official call no longer matches the reviewed evidence"))
          verified
        } }
      case id if AwardPages.byId.contains(id) =>
        val page = AwardPages.byId(id)
        attempt(page.url, onError)(AwardPages.parse(page, client.get(page.url), fetchedAt)).toSeq
      case _ => throw new IllegalArgumentException(s"Unknown source: $source")
    }
  }
}
