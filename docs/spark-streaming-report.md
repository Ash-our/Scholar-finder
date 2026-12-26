# Scholar Finder • Kafka and Spark Structured Streaming

**Oral exam guide · 14 December 2026 · Scala code `486fa34`**

[Illustrated PDF, 6 pages](../output/pdf/scholar-finder-streaming.pdf) · [Interactive walkthrough](spark-walkthrough.html) · [Measurements and recovery evidence](../benchmarks/results/scala-streaming-simplified-2026-12-14.json) · [Implementation plan](spark-rewrite-plan.md)

> I work on Kafka, the two Spark streaming queries and their checkpoints. I also help connect the collectors to Kafka. We keep the latest version of each scholarship and separately count how often each source sends observations. The same scholarship can therefore appear once on the map and twice in an activity count.

## 1. Follow one change

| Open this code | What to explain |
|---|---|
| [Collectors](../scala/src/main/scala/scholarshipmap/Collectors.scala#L70-L85) and [Events](../scala/src/main/scala/scholarshipmap/Events.scala#L57-L70) | Every six hours the collectors check sources, normalize records and compare SHA-256 content fingerprints. An unchanged source record is skipped. A change is published under the scholarship ID. Saving the fingerprint **after** acknowledgement lets the next scan retry a failed send. |
| [KafkaTransport](../scala/src/main/scala/scholarshipmap/KafkaTransport.scala) | Kafka stores a log. The producer writes to `scholarships.raw`. The local broker also acts as the KRaft controller. New topics have three partitions for parallel reads and one replica because only one broker runs locally. A partition has its own ordered offsets. There is no global ordering. |
| [Streaming](../scala/src/main/scala/scholarshipmap/Streaming.scala) | Spark processes new rows in small batches. One input definition feeds two independent queries. Each reads up to 1,000 offsets per trigger. A new query starts at the earliest retained offsets. A returning query uses its checkpoint. |
| [ScholarshipCatalogue](../scala/src/main/scala/scholarshipmap/ScholarshipCatalogue.scala) | `scholarship_catalogue` uses append mode. It receives new input rows. Invalid JSON, schema errors and source mismatches go to `invalid_events`, keyed by topic, partition and offset. Storage failures fail the batch. |
| [ObservationWindows](../scala/src/main/scala/scholarshipmap/ObservationWindows.scala) | `source_observation_windows` counts valid deliveries by UTC window, source and event type. Update mode sends changed totals. MongoDB replaces the total in `stream_windows` under a stable key, so repeating a write of 3 leaves 3. |
| [Shared MongoDB rules](../scala/src/main/scala/scholarshipmap/MongoRepository.scala#L88-L137) | Upsert means insert if missing or update an existing record. A newer observation wins. Equal times use the larger event ID. Original `added_at` stays fixed. The audit records whether the write applied. |

**Why can two deliveries produce one scholarship?** The content hash identifies a version. The event ID combines source, source record, content hash, observation time and optional run ID. A Kafka position identifies a delivery. Two deliberate sends of one event produce two offsets. The catalogue checks the event ID in `ingest_events` and skips the duplicate. The open window counts both.

**What does Kafka guarantee?** `acks=all` waits for all in-sync replicas, possibly just the one local broker. Producer idempotence protects automatic retries. Neither guarantees a MongoDB save. The audit is written after the data. A crash in between can leave the data present and the audit missing. A retry may then report `applied=false`. These writes and Spark's checkpoint share no single transaction. [Kafka producer settings](https://kafka.apache.org/39/configuration/producer-configs/) · [Spark sink semantics](https://spark.apache.org/docs/4.0.3/streaming/apis-on-dataframes-and-datasets.html#using-foreach-and-foreachbatch)

## 2. Why five seconds, five minutes and ten minutes?

- **Five seconds** is the normal processing trigger. It schedules a chance to work. A slow batch can run longer.
- **Five minutes** is the width of a fixed, non-overlapping time group called a tumbling window. A discovery observed at 13:54 belongs to 13:50–13:55. Exactly 13:55 belongs to the next group. Another source or an update has its own count.
- **Ten minutes** is the allowed delay used to compute the watermark. This gives slower sources two reporting intervals of tolerance. Keeping groups longer costs state. Closing them sooner risks excluding valid late observations.

The collector uses the source scan's start as `observed_at`. That is event time. Processing time is when Spark handles it. Spark tracks the maximum event time seen across sources. Its watermark follows that maximum minus ten minutes and can lag by a batch. Idle wall-clock time cannot supply a newer maximum. A watermark allows old groups to leave Spark state. Existing MongoDB totals remain available. [Spark event-time windows](https://spark.apache.org/docs/4.0.3/streaming/apis-on-dataframes-and-datasets.html#window-operations-on-event-time)

**Worked example from the [isolated run](../benchmarks/results/scala-streaming-simplified-2026-12-14.json)**

| Input in arrival order, UTC | Catalogue result | Activity result |
|---|---|---|
| A at 13:40:30, twice, plus two invalid records | One scholarship, one audit, two quarantined messages | Two discoveries |
| Restart, then process A at 13:40:31 | Same scholarship, second audit | Saved count rises to three |
| A gets a new title at 14:00:30 | New title retained | New update group. Watermark reaches **13:50:30** |
| Older A update at 13:52:30 | Older title rejected | Eight minutes late. Window ends at 13:55, so the update counts |
| Different B at 13:20:30 | B saved as a new scholarship | Forty minutes late. Window ended at 13:25. Spark reported one dropped row |

**Why choose ten?** At a five-minute delay the watermark could reach 13:55:30 and close the delayed update's group. Ten minutes kept it open. Beyond ten minutes an event can sometimes still count if its window remains open. The original experiment tested only ten minutes. The [26 December comparison](../benchmarks/README.md#ten-minute-watermark-26-december-2026) replayed 627 real observations using delays of 3, 5, 10 and 15 minutes. Three minutes excluded 400 observations. The others retained all 627. Ten minutes also retained the eight-minute control that five minutes excluded.

## 3. Prove recovery and measure delay

[StreamingScenario](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala) runs real services with synthetic input. `AvailableNow` drains available input and stops. The catalogue and windows queries save separate progress under `data/checkpoints/scala/live/catalogue/` and `windows/` by default. Windows also save partial counts. Replay requires a `.demo` topic and a database ending in `_demo`. Its checkpoint namespace is `scala/demo`.

| Clean restart check | Previous end = next start | End after one new input |
|---|---|---|
| Separate Java processes, old build `1ddfaa4` to simplified `486fa34` | `[0, 2, 0]` | `[0, 3, 0]` |
| Integration scenario, including the two invalid inputs | `[0, 3, 1]` | `[0, 4, 1]` |

Each vector gives the next offset in partitions 0, 1 and 2. Both queries kept their query IDs, changed run IDs and read one new position. In each check **two observations became three**, proving state restoration as well as offset recovery. Re-reading everything could also yield three, which is why we compare offsets. Kafka defaults locally to seven days of retention. `failOnDataLoss=true` raises an error on suspected gaps. A checkpoint cannot restore expired records. [Spark Kafka source](https://spark.apache.org/docs/4.0.3/streaming/structured-streaming-kafka-integration.html)

[StreamingLatency](../scala/src/main/scala/scholarshipmap/StreamingLatency.scala) uses the normal trigger and fresh demo state. One warm-up is excluded. Three waves of ten events are timed individually from observation to the first MongoDB read confirming an applied audit. The test checks the Kafka position and saved rows. Polling adds detection time. The app's `processed_at` precedes writes.

| Result from 30 observations | How to explain it |
|---|---|
| **Median 4.837 s** | Sort the durations and average positions 15 and 16. This describes the middle. |
| **p95 5.528 s** | Round 0.95 × 30 up to rank 29. Only one sample was slower. |
| **7 over 5 s** | Scheduling, writing and confirmation take time. A trigger cannot guarantee a deadline. |

## 4. Show it locally

Use PowerShell 7 and Node.js 24 from the source checkout on D. First setup needs internet. It prepares Java 21, Kafka and MongoDB and builds the Scala 2.13 and React code. The [runtime](../scala/src/main/scala/scholarshipmap/SparkRuntime.scala) uses Spark 4.0.3 with two local execution threads by default. Public Pages shows a saved catalogue. A downloaded launcher follows published code and has separate state.

```powershell
.\scripts\Setup-Project.ps1
.\scripts\Start-Project.ps1
Invoke-RestMethod http://127.0.0.1:8000/api/health
.\scripts\Invoke-Scala.ps1 stats
```

Run setup once. The [startup script](../scripts/Start-Project.ps1) starts services, initializes topics and indexes, and launches the stream, collectors, API and separate 15-minute batch job. Default ports are 8000 for the API, 9092 for Kafka, 9093 for its controller and 27017 for MongoDB.

Open [live activity](http://127.0.0.1:8000/#live) for events and source activity for grouped counts. Check `processor_connected` and both names under `runtime.active_queries`. A heartbeat shows the processor is running. It cannot prove there is no backlog. Check `.runtime/logs` if startup fails. Stop with `.\scripts\Stop-Project.ps1`. Keep the database and checkpoints together.

For the experiment, use a prepared test checkout with dedicated Kafka and MongoDB running. Set `SM_KAFKA_BOOTSTRAP` and `SM_MONGO_URI` to the test endpoints. Never run two workers on the same checkpoint.

```powershell
$env:SM_TEST_SERVICES = '1'
.\scripts\Build-Scala.ps1 -Tasks @('compile', 'writeRuntimeClasspath', 'test')
.\scripts\Invoke-Scala.ps1 integration-test
```

Open the new `.runtime/scenarios/scala-<run>/report.json`. Show `restart`, `windows` and `observation_to_confirmed_storage`. The scenario separates the watermark and timing experiments so synthetic future timestamps cannot affect timing.

## 5. What changed and what remains

The Scala entry point uses the shared Kafka setup. The runner, catalogue and windows follow the diagram. The simplification removed forwarding methods, shared the Mongo upsert code and simplified replay and timing checks. The four runtime files shrank from 249 to 229 lines. The shared collectors, MongoDB rules, batch job, API and web app were left intact.

**Verified on D** · 117 tests passed, zero failed and one optional historical hash test lacked its corpus. Both restart checks, late data, quarantine, replay, snapshot stability and the local API check passed. The API showed two active queries and one applied test event. The [earlier run](../benchmarks/results/scala-streaming-2026-12-14.json) remains available for comparison. These measurements cannot establish a speed improvement.

**26 December follow-up** · The [forced crash experiment](../benchmarks/README.md#forced-driver-crash-26-december-2026) interrupted a separate Spark JVM between the catalogue and audit writes. The two queries resumed at different offsets, recovered the missing audit and counted the three observations once each. The local broker still has no backup replica.
