package scholarshipmap

class SparkJobsSuite extends munit.FunSuite {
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
    val a = Streaming.windowKey("finder", "discovered", "2026-01-01T00:00:00.000Z")
    assertEquals(a.length, 64)
    assertEquals(a, Streaming.windowKey("finder", "discovered", "2026-01-01T00:00:00.000Z"))
    assert(a != Streaming.windowKey("finder", "updated", "2026-01-01T00:00:00.000Z"))
    assert(!Streaming.validEventJson("{malformed"))
    assert(!Streaming.validEventJson("{}"))
  }

  test("benchmark memory measurement is real positive JVM usage") {
    val memory = new Benchmark.PeakMemory
    try { assert(memory.baseline > 0); assert(memory.peak >= memory.baseline) }
    finally memory.close()
  }

  test("a valid replay envelope is excluded from both queries outside demo transport") {
    val record = Domain.scholarship(ujson.Obj("id" -> "route-check", "source_id" -> "official",
      "source_record_id" -> "route-check", "title" -> "Explicit replay routing check", "source_url" -> "https://example.org/award"))
    val event = Events.make(record, java.time.Instant.parse("2026-11-29T00:00:00Z"), mode = "replay", runId = Some("route-test"))
    assert(Streaming.validEventJson(event.render()))
    assert(!Streaming.validEventForRoute(event.render(), "scholarships.raw", "scholarshipmap"))
    assert(!Streaming.validEventForRoute(event.render(), "scholarships.raw", "scholarshipmap_demo"))
    assert(!Streaming.validEventForRoute(event.render(), "scholarships.raw.demo", "scholarshipmap"))
    assert(Streaming.validEventForRoute(event.render(), "scholarships.raw.demo", "scholarshipmap_demo"))
  }

  test("replay timestamp cadence retains legacy microsecond rounding") {
    val base = java.time.Instant.parse("2026-11-29T00:00:00Z")
    assertEquals(Replay.observedAt(base, 1, 3), base.plusNanos(333333000))
    assertEquals(Replay.observedAt(base, 2, 3), base.plusNanos(666667000))
    assertEquals(Replay.observedAt(base, 1, 128), base.plusNanos(7812000))
    assertEquals(Replay.observedAt(base, 2, 1000), base.plusMillis(2))
  }
}
