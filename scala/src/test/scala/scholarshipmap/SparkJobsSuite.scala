package scholarshipmap

class SparkJobsSuite extends munit.FunSuite {
  test("collector and replay producers require acknowledgements and idempotent Kafka retries") {
    import org.apache.kafka.clients.producer.ProducerConfig
    val settings = KafkaTransport.producerSettings(Settings.load())
    assertEquals(settings.getProperty(ProducerConfig.ACKS_CONFIG), "all")
    assertEquals(settings.getProperty(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG), "true")
  }

  test("replay has a dedicated topic, database and checkpoint; repeated selection is stable") {
    val base = Settings.load().copy(mongoDatabase = "catalogue", kafkaTopic = "scholarships.raw", checkpointDir = "test-checkpoints")
    val demo = SparkRuntime.demoConfig(base)
    assertEquals(demo.mongoDatabase, "catalogue_demo")
    assertEquals(demo.kafkaTopic, "scholarships.raw.demo")
    assert(Streaming.checkpointPath(demo).toString.replace('\\', '/').endsWith("/scala/demo"))
    assert(Streaming.checkpointPath(base).toString.replace('\\', '/').endsWith("/scala/live"))
    val again = SparkRuntime.demoConfig(demo)
    assertEquals(again.mongoDatabase, demo.mongoDatabase)
    assertEquals(again.kafkaTopic, demo.kafkaTopic)
  }

  test("generated benchmark workloads are explicitly marked and leave source records alone") {
    val original = ujson.Obj("id" -> "source-1", "title" -> "Study award", "provider" -> "Institute", "description" -> "A real attributed source")
    val before = original.render()
    val workload = Benchmark.workloads(Seq(original), Seq(3))
    assertEquals(workload.head._1, "real_collected")
    assertEquals(workload(1)._1, "generated_variants_3")
    assertEquals(workload(1)._2.map(_("id").str).distinct.size, 3)
    assert(workload(1)._2.forall(_("description").str.contains("benchmark variant")))
    assertEquals(original.render(), before)
  }

  test("window identity is deterministic and isolated by source, kind and start") {
    val a = ObservationWindows.key("finder", "discovered", "2026-01-01T00:00:00.000Z")
    assertEquals(a.length, 64)
    assertEquals(a, ObservationWindows.key("finder", "discovered", "2026-01-01T00:00:00.000Z"))
    assert(a != ObservationWindows.key("finder", "updated", "2026-01-01T00:00:00.000Z"))
    assert(a != ObservationWindows.key("iefa", "discovered", "2026-01-01T00:00:00.000Z"))
    assert(a != ObservationWindows.key("finder", "discovered", "2026-01-01T00:05:00.000Z"))
  }

  test("Spark groups normalized UTC times, keeps deliveries and separates boundaries, sources and kinds") {
    assume(sys.env.get("SM_TEST_SERVICES").contains("1"), "Set SM_TEST_SERVICES=1 for the Spark runtime")
    val config = SparkRuntime.demoConfig(Settings.load())
    val spark = SparkRuntime.session(config, "ObservationWindowTest", withConnectors = false)
    try {
      import spark.implicits._
      val at = java.time.Instant.parse("2026-12-10T12:05:30Z")
      def message(time: ujson.Value, source: String = "finder", kind: String = "discovered"): String = {
        val award = ujson.Obj("id" -> "window", "source_id" -> source, "source_record_id" -> "window",
          "title" -> "Window test", "source_url" -> "https://example.org/award")
        val event = Events.make(award, at, kind, "replay")
        event("observed_at") = time
        event.render()
      }
      val raw = Seq(message(at.toString), message("2026-12-10T14:05:30+02:00"),
        message(ujson.Num(at.getEpochSecond.toDouble)), message("2026-12-10T12:09:59.999Z"),
        message("2026-12-10T12:10:00Z"), message(at.toString, source = "iefa"),
        message(at.toString, kind = "updated"), message("2026-12-10T12:05:30"), "{bad")
        .map(_ -> config.kafkaTopic).toDF("raw", "topic")
      val groups = ObservationWindows.aggregate(raw, config.mongoDatabase).collect().map { row =>
        (row.getString(0), row.getString(1), row.getString(3), row.getString(4)) -> row.getLong(2)
      }.toMap
      val start = "2026-12-10T12:05:00.000Z"
      val end = "2026-12-10T12:10:00.000Z"
      assertEquals(groups, Map(
        ("finder", "discovered", start, end) -> 4L,
        ("finder", "updated", start, end) -> 1L,
        ("iefa", "discovered", start, end) -> 1L,
        ("finder", "discovered", end, "2026-12-10T12:15:00.000Z") -> 1L))
    } finally spark.stop()
  }

  test("Spark insights order minute-precision, offset and date-only deadlines like the catalogue") {
    assume(sys.env.get("SM_TEST_SERVICES").contains("1"), "Set SM_TEST_SERVICES=1 for the Spark runtime")
    val spark = SparkRuntime.session(SparkRuntime.demoConfig(Settings.load()), "DeadlineTest", withConnectors = false)
    try {
      import spark.implicits._
      import org.apache.spark.sql.functions._
      val rows = Seq(
        ("bristol", "2027-03-19T13:00Z", None, "open"),
        ("earlier", "2027-03-19T14:30:00+02:00", None, "open"),
        ("local-day", "2027-03-19", Some("Asia/Tokyo"), "open"),
        ("later", "2027-03-19T15:00:00Z", None, "open"),
        ("closed", "2027-01-01", None, "closed"),
        ("rolling", null, None, "open")
      ).toDF("id", "deadline", "deadline_timezone", "application_state")
        .withColumn("title", $"id").withColumn("title_ar", lit(null).cast("string"))
        .withColumn("countries", array(lit("GB"))).withColumn("degrees", array(lit("master")))
        .withColumn("fields", array(lit("biology"))).withColumn("funding", lit("full"))
        .withColumn("source_id", lit("official")).withColumn("official_url", lit("https://example.org"))
        .withColumn("identity_resolved", lit(true))
      val results = SparkSqlInsights.compute(spark, rows, java.time.Instant.parse("2026-12-26T12:00:00Z"), 6L)
      val upcoming = results("upcoming_deadlines").arr.toList
      assertEquals(upcoming.map(_("id").str), List("earlier", "bristol", "local-day", "later"))
      assertEquals(upcoming(1)("deadline").str, "2027-03-19T13:00Z")
    } finally spark.stop()
  }

  test("benchmark memory measurement is real positive JVM usage") {
    val memory = new Benchmark.PeakMemory
    try { assert(memory.baseline > 0); assert(memory.peak >= memory.baseline) }
    finally memory.close()
  }

  test("latency uses a sorted median and nearest-rank p95") {
    intercept[IllegalArgumentException](StreamingLatency.percentiles(Seq.empty))
    assertEquals(StreamingLatency.percentiles(Seq(7.0)), (7.0, 7.0))
    assertEquals(StreamingLatency.percentiles(Seq(9.0, 1.0, 3.0)), (3.0, 9.0))
    assertEquals(StreamingLatency.percentiles((1 to 30).reverse.map(_.toDouble)), (15.5, 29.0))
  }

  test("decoding rejects malformed JSON and missing event fields") {
    assert(Streaming.decode("{malformed", "scholarships.raw", "scholarshipmap").isFailure)
    assert(Streaming.decode("{}", "scholarships.raw", "scholarshipmap").isFailure)
  }

  test("a valid replay envelope is excluded from both queries outside demo transport") {
    val record = Domain.scholarship(ujson.Obj("id" -> "route-check", "source_id" -> "official",
      "source_record_id" -> "route-check", "title" -> "Explicit replay routing check", "source_url" -> "https://example.org/award"))
    val event = Events.make(record, java.time.Instant.parse("2026-11-29T00:00:00Z"), mode = "replay", runId = Some("route-test"))
    val raw = event.render()
    assertEquals(Domain.event(ujson.read(raw))("event_id"), event("event_id"))
    assert(Streaming.decode(raw, "scholarships.raw", "scholarshipmap").isFailure)
    assert(Streaming.decode(raw, "scholarships.raw", "scholarshipmap_demo").isFailure)
    assert(Streaming.decode(raw, "scholarships.raw.demo", "scholarshipmap").isFailure)
    assert(Streaming.decode(raw, "scholarships.raw.demo", "scholarshipmap_demo").isSuccess)
  }

  test("replay timestamp cadence retains legacy microsecond rounding") {
    val base = java.time.Instant.parse("2026-11-29T00:00:00Z")
    assertEquals(Replay.observedAt(base, 1, 3), base.plusNanos(333333000))
    assertEquals(Replay.observedAt(base, 2, 3), base.plusNanos(666667000))
    assertEquals(Replay.observedAt(base, 1, 128), base.plusNanos(7812000))
    assertEquals(Replay.observedAt(base, 2, 1000), base.plusMillis(2))
  }
}
