package scholarshipmap

class WatermarkTraceSuite extends munit.FunSuite {
  import WatermarkTrace.{Batch, Event, validate}

  private val first = Batch(0, 600001, Vector(0, 1), Vector(Event("finder", "discovered", 1200001)))
  private val idle = Batch(600001, 600001, Vector(0, 1), Vector.empty)
  private val late = Batch(600001, 600001, Vector(1, 1), Vector(Event("iefa", "discovered", 599999)))

  test("idle and late batches keep the maximum and align five-minute boundaries") {
    validate(Seq(first, idle, late))
    assertEquals(late.events.head.end, 600000L)
    assertEquals(late.events.head.copy(at = 600000).end, 900000L)
  }

  test("missing deliveries, offset rollback and discontinuous watermarks invalidate the trace") {
    intercept[IllegalArgumentException](validate(Seq(first, late.copy(events = Vector.empty))))
    intercept[IllegalArgumentException](validate(Seq(first, idle.copy(offsets = Vector(1, 0)))))
    intercept[IllegalArgumentException](validate(Seq(first, idle.copy(watermark = 0))))
    intercept[IllegalArgumentException](validate(Seq(first, late.copy(next = 0))))
  }
}
