package scholarshipmap.collectors

import java.nio.file.{Files, Paths}
import java.time.Instant
import java.util.concurrent.Executors
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.Duration
import scala.util.control.NonFatal
import scholarshipmap.{Catalog, Domain}
import ujson.{Arr, Null, Obj}

/** Recheck existing public records using the production collectors, without a database or event stream. */
object FallbackRefresh {
  final case class Result(updates: Seq[Obj], failed: Int)

  // The catalogue owns the original source, ID, cycle, attribution and enrichment.
  // A new cycle requires a reviewed catalogue export, even when its URL is unchanged.
  private val evidenceFields = Set("official_verified_at", "official_url", "open_evidence", "reported_status",
    "verification_note", "identity_resolved", "opens_at", "deadline", "deadline_text", "deadline_timezone",
    "deadline_confidence")

  private def direct(record: Obj, parsed: Obj): Obj = {
    if (Seq("id", "title", "cycle", "source_url").exists(k => parsed(k) != record(k)))
      Verification.unconfirmed(record)
    else Json.merge(record, Obj.from(parsed.obj.filter { case (key, _) => evidenceFields(key) }))
  }

  private[scholarshipmap] def refresh(rows: Seq[Obj], rules: Obj, client: PageClient, clock: () => Instant): Result = {
    var failed = 0
    val updates = rows.flatMap { raw =>
      val record = Domain.scholarship(Obj.from(raw.obj.iterator.filterNot(_._1 == "application_state")))
      val source = record("source_id").str
      val id = record("id").str
      val now = clock()
      def onError(url: String, error: Throwable): Unit = {
        failed += 1
        System.err.println(s"Official check failed for $id (${error.getClass.getSimpleName})")
      }
      if (Catalog.applicationState(record, now) == "closed") None
      else {
        val next = try {
          AwardPages.byId.get(source) match {
            case Some(page) => direct(record, AwardPages.parse(page, client.get(page.url), now))
            case None if source == "amideast" =>
              val url = record("source_url").str
              require(url.startsWith(Adapters.amideastBase + "/"), "Unexpected Amideast URL")
              direct(record, Adapters.parseAmideastDetail(client.get(url), url, now))
            case None => Verification.verifyOne(record, rules, client, onError, now)
          }
        } catch {
          case NonFatal(error) => onError(record("source_url").str, error); record
        }
        if (next == record) None
        else {
          require(Seq("id", "source_id", "source_record_id", "cycle", "title").forall(k => record(k) == next(k)),
            s"Refusing to change the identity of $id")
          val changed = Json.merge(record, Obj.from(next.obj.filter { case (key, _) => evidenceFields(key) }))
          Option.when(changed != record)(changed)
        }
      }
    }
    Result(updates, failed)
  }

  // A second source explicitly named in a reviewed rule can be checked before
  // its first verification. Only rule URLs may extend the host allowlist.
  private[scholarshipmap] def reviewedUrl(row: Obj, rules: Obj): Option[String] =
    rules.obj.get(row("id").str).orElse {
      rules.obj.valuesIterator.find(rule =>
        Json.arr(rule, "listings").nonEmpty && Verification.matchesRecord(row, rule))
    }.map(_("url").str)

  def main(args: Array[String]): Unit = {
    require(args.length == 2, "Expected input catalogue and output changes file")
    val root = Paths.get("").toAbsolutePath
    val rules = Verification.rules(root)
    val rows = ujson.read(Files.readString(Paths.get(args(0))))("items").arr.toSeq.map(v => Obj.from(v.obj))
    // Group by the configured destination, never by an arbitrary URL in the snapshot.
    // Each host has its own robots policy, request pacing and rate-limit state.
    val supportingHosts = rules.obj.values.map(Verification.pageHosts).toSeq.groupMap(_.head)(_.tail)
    val configuredHosts = supportingHosts.keySet + ApplicationPortal.host
    val groups = rows.flatMap { row =>
      val source = row("source_id").str
      val adapterUrl = AwardPages.byId.get(source).map(_.url)
        .orElse(Option.when(source == "amideast")(Adapters.amideastBase))
      // A reusable rule or Campus France form may cover a differently named record.
      val existingHost = Option.when(row("official_verified_at") != Null && row("official_url") != Null)(
        java.net.URI.create(row("official_url").str).getHost).filter(configuredHosts)
      reviewedUrl(row, rules).orElse(adapterUrl).map(url => java.net.URI.create(url).getHost)
        .orElse(existingHost).map(_ -> row)
    }.groupMap(_._1)(_._2)
    implicit val executor = ExecutionContext.fromExecutorService(Executors.newFixedThreadPool(4))
    val results = try {
      val checks = Future.traverse(groups.toSeq) { case (host, batch) =>
        Future {
          val client = new PublicClient(host +: supportingHosts.getOrElse(host, Seq.empty).flatten.distinct)
          try refresh(batch, rules, client, () => Instant.now()) finally client.close()
        }
      }
      Await.result(checks, Duration.Inf)
    } finally executor.shutdown()
    val result = Result(results.flatMap(_.updates), results.map(_.failed).sum)
    val renewed = result.updates.count(_("official_verified_at") != Null)
    println(s"Renewed $renewed checks, changed ${result.updates.size - renewed} other records, ${result.failed} checks failed.")
    require(renewed > 0 || result.failed == 0, "No successful verification during a failed refresh")
    val deltas = result.updates.map(row => Obj.from(row.obj.filter { case (k, _) => k == "id" || evidenceFields(k) }))
    Files.writeString(Paths.get(args(1)), ujson.write(Arr.from(deltas)))
  }
}
