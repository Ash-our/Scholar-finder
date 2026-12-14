# Scholar Finder • Spark Structured Streaming

**Study guide, implementation and test results · 14 December 2026**

[Recorded experiment](../benchmarks/results/scala-streaming-2026-12-14.json) · [Interactive walkthrough](spark-walkthrough.html) · [Scope and plan](spark-rewrite-plan.md) · [Local setup](#8-how-to-run-and-explain-the-local-setup)

## 1. What I built and verified

**Both paths in the diagram work with Kafka, Spark and MongoDB. Both experiments in the original assignment passed on the revised code.** I measured 30 synthetic observations, verified that a checkpoint restored both Kafka progress and a partial count, and tested events on either side of the lateness allowance.

The code was verified at `07de3c2` on `codex/spark-pipeline-recovery`. The starting revision was `289d41b`. These changes are local to this branch. A previously installed copy or a launcher following a published main release can still run different code.

| Task | Result |
|---|---|
| Restore a buildable baseline | Removed 21 lines of unresolved Kafka merge conflict from [Main.scala 15–19](../scala/src/main/scala/scholarshipmap/Main.scala#L15-L19). Kept the shared producer setup and existing source registration. Commit `3a3ecf9`. |
| Make the implementation follow the diagram | [Streaming.scala 17–66](../scala/src/main/scala/scholarshipmap/Streaming.scala#L17-L66) coordinates Kafka, checkpoints and the two queries. [ScholarshipCatalogue.scala 12–39](../scala/src/main/scala/scholarshipmap/ScholarshipCatalogue.scala#L12-L39) handles valid and invalid deliveries. [ObservationWindows.scala 12–50](../scala/src/main/scala/scholarshipmap/ObservationWindows.scala#L12-L50) owns event-time grouping and saved counts. Commit `f9e4134`. |
| Keep time interpretation consistent | Both paths now use the normalized domain event. The previous window path validated a timestamp, discarded the result, then parsed raw JSON again. A new Spark test checks ISO UTC, a time-zone offset and numeric epoch seconds together. |
| Measure and verify | [StreamingScenario.scala 68–89](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L68-L89) keeps the recovery and timing exercises separate. [StreamingLatency.scala 11–76](../scala/src/main/scala/scholarshipmap/StreamingLatency.scala#L11-L76) measures the real path after a warm-up. Spark's actual watermark, accepted late observation and excluded old window are checked. Commit `07de3c2`. |
| Preserve colleagues' work | No changes to scrapers, source selection, enrichment, shared Mongo write policy, API, React, batch analysis, deployment or user data. The shared collector boundary was tested through the shared producer and a failed-acknowledgement collector fixture. |

**How much to read.** Start with the short explanation below. Practice the five stages in section 5, the ten-minute answer in section 4 and the numbers in section 6. For a live demo use section 8.

**What ran.** The Scala suite reported 116 passed, zero failed and one optional skip out of 117. The skipped migration case requires an external legacy hash corpus. The standard identity fixtures ran. The first full-suite run lacked a map fixture in the D test copy. Copying that tracked asset and rerunning resolved the test failure. The clean baseline build showed three existing Java deprecation warnings in source adapters and normalization. The [evidence bundle](../benchmarks/results/scala-streaming-2026-12-14.json#L303) includes the two-process upgrade check and a live-mode API check using an isolated replay message. No external source scrape, browser release or cloud deployment was needed.

**Code size.** The runner went from 159 to 105 lines. The catalogue and aggregation logic are now separate files of roughly 40 and 50 lines. The integration experiment's former 161-line `run` now has a short outline with named verification steps. The entire change adds lines for validation, diagnostics and tests. The reading path is shorter, and there are no new servers to install.

### Diagram checklist

| Your diagram or assignment | What I found | Where to prove it |
|---|---|---|
| Read Kafka and trigger every five seconds | Implemented in normal mode. The experiment also uses bounded runs. | [Streaming.scala 37–66](../scala/src/main/scala/scholarshipmap/Streaming.scala#L37-L66) |
| Validate schema and identity | Field checks, nested scholarship and matching source IDs are implemented. The consumer trusts supplied hashes. | [Domain.scala 214–225](../scala/src/main/scala/scholarshipmap/Domain.scala#L214-L225) |
| Isolate broken messages | Implemented. The experiment quarantined two records. | [ScholarshipCatalogue.scala 14–39](../scala/src/main/scala/scholarshipmap/ScholarshipCatalogue.scala#L14-L39) |
| Order by observation time and event ID | Implemented. Newer records win, with a deterministic tie break. | [MongoRepository.scala 88–122](../scala/src/main/scala/scholarshipmap/MongoRepository.scala#L88-L122) |
| Upsert without duplicating a catalogue event | Implemented. Two sends yielded one scholarship and one audit. | [StreamingScenario.scala 123–136](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L123-L136) |
| Five-minute windows by source and event type | Implemented. The count includes repeated valid deliveries. | [ObservationWindows.scala 12–31](../scala/src/main/scala/scholarshipmap/ObservationWindows.scala#L12-L31) |
| Ten-minute watermark and late arrivals | Implemented. One late metric row was dropped and its scholarship was saved. | [StreamingScenario.scala 159–190](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L159-L190) |
| Median and p95 from observation to storage | Measured on 30 warmed-up synthetic observations with a real Kafka, Spark and MongoDB path. | [Samples and summary](../benchmarks/results/scala-streaming-2026-12-14.json#L110-L301) |
| Resume from a checkpoint in an isolated experiment | Demonstrated for both queries after a clean Spark context restart. | [Saved restart evidence](../benchmarks/results/scala-streaming-2026-12-14.json#L19-L89) |
| Explain windows, watermark and repetition | You can demonstrate all three using the same five stages in section 5. | [Original project design](superpowers/specs/2026-11-26-scholarship-map-design.md#L149-L154) |

### The answer to learn first

> I process scholarship changes from Kafka with two Spark queries. The first keeps the newest valid scholarship in MongoDB and records each event ID once. The second counts valid messages per source and event type in five-minute windows. Its ten-minute watermark lets Spark release old counting state. Separating the two means a late scholarship can still be saved. I tested recovery by checking both Kafka positions and a count that continued from two to three.

> أقرأ أحداث المنح من Kafka باستعلامين في Spark. الأول يحفظ أحدث نسخة صالحة من المنحة ويسجّل معرّف كل حدث مرة واحدة. الثاني يعدّ الرسائل الصالحة حسب المصدر والنوع ضمن نوافذ مدتها خمس دقائق. تتقدّم العلامة المائية مع وقت الأحداث، وتسمح بإزالة حالة النوافذ القديمة من ذاكرة المعالجة. لذلك قد تُحفظ منحة متأخرة حتى لو لم تدخل في الإحصاء. بعد إعادة تشغيل Spark تأكدت أن العدّاد أكمل من اثنتين إلى ثلاث، وأن الاستعلامين استأنفا القراءة من الموضع المحفوظ.

## 2. Where your part begins and ends

**Red means you own Kafka, both Spark queries and checkpoint recovery.** You also own the timing and recovery proof. **Yellow means shared collector responsibility.** Be able to explain how a record is normalized, checked against prior content and acknowledged by Kafka. The other boxes matter as inputs or outputs. Leave questions about source-specific scraping rules, the website, Spark SQL and similarity matching to their respective owners.

**Your shared collector handoff.** The collector reads source pages, standardizes fields, checks official evidence where applicable and enriches the location. It compares the new digest with the prior digest for the pair of source ID and source record ID. For a change it publishes the scholarship under its ID, waits for Kafka, then stores the new digest. A failed send leaves that digest unchanged so the next scan can try again. If publication succeeds but the process stops before saving the digest, a subsequent run can publish a new observation. This is why the transport, catalogue and analytics have separate repetition rules. See [the collector logic](../scala/src/main/scala/scholarshipmap/Collectors.scala#L70-L85) and [the failed acknowledgement test](../scala/src/test/scala/scholarshipmap/CollectorsSuite.scala#L226-L232).

**Your Kafka setup.** The local broker stores the log and its controller manages topic metadata. This single machine combines both roles in KRaft mode. The topic setup asks Kafka which topics already exist and creates only missing ones. Three partitions allow parallel reading. One replica fits a one-broker lab. These values describe newly created topics. The code preserves any existing topic settings. The broker disables automatic topic creation, so a misspelled topic cannot silently start a second empty stream. See [the broker configuration](../scripts/Start-LocalServices.ps1#L45-L61) and [topic initialization](../scala/src/main/scala/scholarshipmap/KafkaTransport.scala#L12-L30).

```text
Scheduled collectors ── change detected ──► Kafka topic scholarships.raw
                                               │
                  ┌────────────────────────────┴──────────────────────┐
                  ▼                                                   ▼
       scholarship_catalogue                               source_observation_windows
       Validate each message                               Keep valid observations
          ├─ invalid → invalid_events                       Group by time + source + type
          └─ valid   → ordered Mongo writes                 Save each changed total
                  │                                                   │
     source_records · scholarships                              stream_windows
              ingest_events
                  │                                                   │
       checkpoint /catalogue                                checkpoint /windows
```

Each query reads the same topic and maintains its own progress. The checkpoints live on disk separately from the Mongo collections. The API reads MongoDB. Opening the website does not start a new streaming query per visitor.

### From a website change to a Kafka message

1. A **collector** checks a public source. The usual schedule is every six hours. It normalizes the record and calculates a **content hash**, a fingerprint for comparing versions. Unchanged records are skipped. The collector saves the new fingerprint after successful publication. A failed send can therefore be retried. See [Collectors.scala 55–87](../scala/src/main/scala/scholarshipmap/Collectors.scala#L55-L87) and [the local schedule](../scripts/Start-Project.ps1#L51-L53).
2. An **event** is a JSON message saying something happened to a scholarship. The normal collector emits `discovered` or `updated`. The schema also accepts `closed`. The event contains the scholarship itself and information about who observed it and when. Direct imports can bypass Kafka, so use the Kafka path to demonstrate Spark.
3. **Kafka** stores an ordered log of messages that consumers can read independently. The **producer** sends, a **broker** stores, a **topic** names the log, a **partition** is one ordered part, and an **offset** is a position within a partition. A **consumer** reads those positions. Kafka lets collection continue while Spark restarts, within retention limits. [Kafka concepts](https://kafka.apache.org/39/getting-started/introduction/)
4. Here the message key is the scholarship ID. With the same partitioner and partition count, the same key goes to the same partition. There is no single order across all partitions. Even a perfectly ordered log can contain old observations sent late. This is why the catalogue checks observation time.
5. New topics use three partitions and one replica. The local setup uses one broker and seven days of default retention. `acks=all` waits for the in-sync replicas, which can be just one here. Producer idempotence protects automatic send retries. Two deliberate sends can still occupy two offsets. A single broker has no spare machine for a disk failure. See [KafkaTransport.scala 13–52](../scala/src/main/scala/scholarshipmap/KafkaTransport.scala#L13-L52), [local Kafka settings](kafka.md) and [Kafka producer guarantees](https://kafka.apache.org/39/configuration/producer-configs/).

### Four identifiers you should be able to distinguish

| Identifier | Question it answers | Does it change on another send of the same event? |
|---|---|---|
| `scholarship.id` | Which scholarship or application cycle is this? | No |
| `content_hash` | Did the normalized content change? | No. Fetch time and storage-owned fields are excluded. |
| `event_id` | Which observation is this? | No for an identical event. A new observation time or run can generate a new ID. |
| Topic, partition and offset | Which Kafka delivery is this? | Yes for another separately published message. Rereading the same position keeps its identity. |

[Events.scala 57–70](../scala/src/main/scala/scholarshipmap/Events.scala#L57-L70) builds `event_id` with SHA-256 over the source, source record, content digest, normalized UTC observation time and optional run ID. Event type and mode are outside that formula. [Replay.scala 32–71](../scala/src/main/scala/scholarshipmap/Replay.scala#L32-L71) reuses a stored base time for the same replay run and checks the snapshot and rate. This makes repeatable tests possible. Changing the hashing rules would also change old identities.

## 3. What Spark does with the message

**Structured Streaming** treats arriving data like a table that keeps growing. You describe transformations once. Spark applies them to new groups of rows called **micro-batches**. A **DataFrame** is a table with named columns. A **query** is a running computation. A **sink** is where its output is written. The **driver** starts and coordinates the work. Tasks process pieces of the data called Spark partitions. Those are distinct from the partitions Kafka uses to store messages.

The project uses [Scala 2.13.16 and Spark 4.0.3](../build.sbt#L1-L25), [Java 21](../scripts/Scala-Environment.ps1#L1-L10) and UTC. The default `local[2]` gives Spark two local execution threads. The two shuffle partitions configure how grouped data is divided during aggregation. Neither number specifies the count of Kafka partitions or queries. See [Settings.scala 6–17](../scala/src/main/scala/scholarshipmap/Settings.scala#L6-L17) and [SparkRuntime.scala 15–32](../scala/src/main/scala/scholarshipmap/SparkRuntime.scala#L15-L32).

| Timing setting | What it controls | Practical consequence |
|---|---|---|
| Six hours | Normal source check schedule | A website edit can take hours to be observed. |
| Five seconds | Normal processing trigger | Spark tries to start work on this cadence. A busy batch can take longer. |
| Five minutes | Event-time window width | Determines which observations are counted together. |
| Ten minutes | Watermark delay | Controls how far event time can advance before old counts become eligible for cleanup. |
| Five seconds | Separate runtime heartbeat | Reports that the worker is alive. It says nothing about a particular write. |
| About three seconds | Live page polling on the newest page | The browser can display a saved event later. Older pages stay stable. |

[Streaming.scala 37–66](../scala/src/main/scala/scholarshipmap/Streaming.scala#L37-L66) limits each query to 1,000 offsets per trigger across the topic. `earliest` starts a fresh query at the earliest retained positions. Existing checkpoints restore saved positions. `failOnDataLoss=true` makes suspected missing input a visible error. `AvailableNow` drains the data available at the start in one or more batches and then exits. See the [Spark Kafka guide](https://spark.apache.org/docs/4.0.3/streaming/structured-streaming-kafka-integration.html) and [trigger behavior](https://spark.apache.org/docs/4.0.3/streaming/apis-on-dataframes-and-datasets.html#triggers).

### Query A • Keep the catalogue correct

Read [ScholarshipCatalogue.scala 14–39](../scala/src/main/scala/scholarshipmap/ScholarshipCatalogue.scala#L14-L39) alongside [MongoRepository.scala 88–137](../scala/src/main/scala/scholarshipmap/MongoRepository.scala#L88-L137).

1. `foreachBatch` receives a batch and its ID. `foreachPartition` opens one repository per Spark partition and closes it afterward. This avoids opening a new database client for every message.
2. `Domain.event` validates the schema, timestamps, event type, nested scholarship and matching source IDs. An omitted version defaults to 1. Unsupported versions fail. The consumer checks ID length and hash type but does not independently regenerate the supplied digests. Replay requires both a `.demo` topic and a `_demo` database.
3. Malformed or wrongly routed input goes to `invalid_events` with a reason and bounded raw text. Its key is `topic:partition:offset`, so retrying that position keeps one entry. A database outage is allowed to fail the work so it can be retried. It should never be counted as bad user data.
4. A known `event_id` in `ingest_events` returns `duplicate`. For new IDs the code strips incoming storage metadata and handles a changed application cycle separately. An **upsert** inserts a missing document or updates an eligible existing document. The source-specific record and the public scholarship are written separately.
5. The larger pair `(observed_at, event_id)` wins for each key. If times tie at MongoDB's [millisecond precision](https://www.mongodb.com/docs/manual/reference/bson-types/#date), the lexicographically larger ID wins. This gives a repeatable answer. A hash cannot tell which same-millisecond change really happened first. `added_at` stays fixed. `first_streamed_at` keeps the earliest streaming time.
6. The audit is written last, keyed by event ID. An older observation can receive a `stale` result and an audit while leaving the newest title untouched. A late observation for a previously unseen scholarship can still create a row.

**Idempotence** means repeating the same work leaves the intended result stable. Spark can repeat a `foreachBatch` write. MongoDB provides [single-document atomicity](https://www.mongodb.com/docs/manual/core/write-operations-atomicity/), and these several writes do not share one transaction. Say “retry-safe catalogue writes with one audit key per event.” Avoid promising end-to-end exactly-once delivery. A failed audit can leave the scholarship already saved. On retry the current implementation may report `applied=false` even if that same event is already current. [MongoRepositorySuite.scala 76–86](../scala/src/test/scala/scholarshipmap/MongoRepositorySuite.scala#L76-L86) exercises this failure path. [Spark sink semantics](https://spark.apache.org/docs/4.0.3/streaming/apis-on-dataframes-and-datasets.html#using-foreach-and-foreachbatch)

## 4. Query B • Count observations over time

A **window** is a time range used to group events. Without a window you could know that Finder sent 250 updates in total. With a window you can ask how many it sent between 12:05 and 12:10, compare that with the next period and spot a burst.

The key lines in [ObservationWindows.scala 26–27](../scala/src/main/scala/scholarshipmap/ObservationWindows.scala#L26-L27) are small enough to explain one at a time.

```scala
observations.withWatermark("observed_at", Delay)
  .groupBy(window(col("observed_at"), Width), col("source_id"), col("event_type"))
  .count()
```

- **Event time** (`observed_at` / وقت الرصد) comes from the producer. **Processing time** is when Spark handles it. Neither is the scholarship deadline or original publication date. A message observed at 12:09 and processed at 12:11 belongs to the earlier window while it is still eligible.
- **Tumbling windows** are adjacent and never overlap. `[12:05, 12:10)` includes 12:05:00 and excludes 12:10:00. Exactly 12:10:00 starts the next window. A sliding window could count an event in several overlapping ranges. A session window would group activity until an inactivity gap. This project needs one bucket per observation.
- **Grouping** uses window, source and event type. Two Finder discoveries, one Finder update and one IEFA discovery in the same period yield three counters with values 2, 1 and 1.
- **State** is Spark's working memory of partial totals across batches, backed by a checkpoint. Without cleanup a long-running query could keep accumulating old groups.
- **Watermark** (العلامة المائية) is Spark's estimate of how far event time has progressed. Here think of it as the largest valid observation time processed so far minus ten minutes. It advances across batches and can lag. It applies across the input before grouping by source. A single future-dated record can therefore affect other sources.
- **Lateness** under the configured delay is protected from watermark drops. Beyond that allowance an event may still count if its window is open. Once the watermark has passed a window's end and Spark has evicted its state, a later arrival for that window can be left out of analytics. Ten quiet minutes on a clock do not advance event time. [Spark windowing and watermark guarantees](https://spark.apache.org/docs/4.0.3/streaming/apis-on-dataframes-and-datasets.html#handling-late-data-and-watermarking)
- **Update mode** publishes changed totals while the window is open. A count can appear immediately and change later. Append mode for this aggregation would wait for finalized windows. Complete mode would output the full result table. Update fits a changing source activity panel.
- **Persistence** uses a stable hash of source, type and window start. MongoDB `$set` writes the whole new count, so writing the same total twice keeps it stable. Evicting Spark state leaves saved Mongo history intact. `source_observation_windows` is the query name. `stream_windows` is the collection. See [ObservationWindows.scala 33–52](../scala/src/main/scala/scholarshipmap/ObservationWindows.scala#L33-L52).

### Why ten minutes? A defensible answer for the professor

> We need a count for each five-minute interval. Some changes can arrive out of order because a source scan starts earlier, verification takes longer or publication is retried. We allow ten minutes of event-time disorder, equivalent to two reporting intervals. A shorter delay would close some groups too soon. A longer delay would keep more groups and checkpoint state active. We tested that trade-off with an eight-minute delay and a forty-minute delay. Ten minutes is a design choice in the project brief. The experiments show its behavior. Choosing an optimum would require the distribution of real arrival delays.

> اخترنا نافذة مدتها خمس دقائق حتى نقارن عدد الرسائل من كل مصدر حسب نوع الحدث خلال فترات منتظمة. قد تصل رسالة متأخرة بسبب اختلاف سرعة جمع البيانات والتحقق منها. اخترنا عشر دقائق لأنها تسمح بفارق زمني يعادل فترتين من فترات التجميع. في تجربتنا احتُسبت رسالة تأخرت ثماني دقائق، بينما حُفظت منحة تأخرت أربعين دقيقة في الكتالوج واستُبعدت من الإحصاء. زيادة المدة ترفع كمية الحالة التي يحتفظ بها سبارك، وتقليلها قد يستبعد رسائل مفيدة. لإثبات أن عشر دقائق هي القيمة المثلى نحتاج إلى قياس التأخر الفعلي لمصادرنا.

**Show the arithmetic.** The largest observation time after the update was 13:35:30 UTC. The out-of-order update was stamped 13:27:30, eight minutes earlier. Its group was `[13:25, 13:30)`. Compare the end of that group with the watermark after the later data has been processed.

| Assumed delay | Approximate watermark | Consequence for that group |
|---|---|---|
| 5 minutes | 13:30:30 | The end at 13:30 has passed. Spark could discard that group once cleanup runs. |
| **10 minutes, actually executed** | **13:25:30** | The end is ahead. The update counted once. The older title could not replace the newer catalogue version. |
| 20 minutes | 13:15:30 | The group is still eligible. More old groups can remain in state. |

The five- and twenty-minute rows are calculations for comparison. Only the ten-minute setting was executed. [The test reads Spark's watermark directly](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L159-L191). The guarantee is one-sided. An event beyond ten minutes can sometimes still count while its group remains open. A watermark is independent of the catalogue and does not remove its data.

**How to choose a value from evidence.** For every valid input, record the maximum event time seen before the batch and the input's observation time. The positive part of their difference estimates disorder. Compare each window end with candidate watermarks and count which groups would be lost per source. Track the number of live groups, memory, checkpoint size and processing time as well. Choose the smallest delay that meets an agreed tolerance for missed observations. A slow source can be affected by a faster source since this query uses one input watermark. The p95 time to confirm a Mongo write answers a different question.

### Three kinds of repetition

| Situation | Catalogue | Window |
|---|---|---|
| Spark retries saving the same output after a failure | Existing event ID or ordering guard protects the current document. | Writing a total of 3 twice leaves 3. |
| Publisher sends the identical event twice at two offsets | One scholarship and one event audit. | Two valid deliveries count twice if eligible. |
| Another observation has new time and ID for the same scholarship | Usually one scholarship and two audits. An older version can be stale. | Both eligible messages count in their respective groups. |

A watermark handles late data and state size. It does no duplicate detection here. Switching to unique events would change the question the chart answers and require a separate design decision.

## 5. How to demonstrate your actual experiment

[Step through the example offline](spark-walkthrough.html) or read the table. These UTC times follow from the saved window start and the offsets constructed in [StreamingScenario.scala 97–136](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L97-L136). They are **synthetic event times**. The test advances timestamps without waiting twenty real minutes.

| Phase | What enters Kafka | What should you point to? |
|---|---|---|
| 1. Repeat and reject | Scholarship A at 13:15:30 is published twice. One malformed JSON and one source mismatch follow. | 1 scholarship, 1 audit, 2 invalid records. The 13:15 discovery window counts 2. |
| 2. Stop and resume | Stop Spark. Publish a new observation of A at 13:15:31. Recreate Spark and read the same checkpoints. | Still 1 scholarship. Audits go from 1 to 2. The same window goes from 2 to 3. |
| 3. Move time forward | A title update at 13:35:30 goes through a separate bounded phase. | A's title changes and its original `added_at` stays fixed. The watermark can move to about 13:25:30. The update belongs to a different group. |
| 4. Arrive eight minutes late | A prior update for A at 13:27:30 arrives as numeric epoch seconds. | Its 13:25–13:30 group counts 1. The audit is marked stale for the catalogue. A's newest title stays unchanged. |
| 5. Arrive forty minutes late | Scholarship B was observed at 12:55:30 and arrives last. | B is saved. Its 12:55–13:00 group is absent and Spark reports one dropped metric row. The phase ends with 2 scholarships and 5 distinct audits. |

The count of two scholarships describes this phase. The later snapshot and replay steps add data. The latency experiment uses its own database. The expired example uses a different scholarship ID. The eight-minute example also verifies that an older update leaves the current title intact. Further stale-update cases appear in [MongoRepositorySuite.scala 27–42](../scala/src/test/scala/scholarshipmap/MongoRepositorySuite.scala#L27-L42).

### Why the restart proof is convincing

A **checkpoint** (نقطة استئناف) stores query identity, processing progress and, for a stateful query, intermediate totals. Kafka retains the messages. Mongo holds the results. Together these let an interrupted reader continue without reconstructing all history. The default directories are `data/checkpoints/scala/live/catalogue` and `data/checkpoints/scala/live/windows`. Ordinary replay uses `scala/demo`. Two running writers must never share a checkpoint directory.

The test creates a fresh topic, database and checkpoint tree for the run. This is logical isolation on the configured Kafka and Mongo servers. It finishes bounded batches, stops the Spark context and creates a new context inside the same JVM. A **JVM** is the Java process running Scala. A second upgrade experiment used different JVM processes on isolated checkpoints. A sudden process crash during a write remains a separate experiment.

| Proof for both queries | Saved state | After restart |
|---|---|---|
| Spark identity | Original application and run IDs | Different application and run IDs. The test asserts each logical query ID stayed the same. |
| Kafka positions for partitions 0, 1, 2 | End `[0, 3, 1]` | Start `[0, 3, 1]`, then end `[0, 4, 1]` |
| Catalogue | 1 audit, 1 scholarship | Original audit unchanged, 2 audits, 1 scholarship |
| Window state for the original group | 2 valid deliveries | 3 valid deliveries |

End offsets point to the next position. Partition 1 consumed offset 3 and advanced to 4. **The 2 → 3 result matters most.** Reading just the new message without restoring state could produce 1. Reading everything again might still produce 3. Matching the offsets as well rules out that second explanation. See [StreamingScenario.scala 30–46](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L30-L46), [StreamingScenario.scala 138–157](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L138-L157), [the recorded values](../benchmarks/results/scala-streaming-2026-12-14.json#L19-L89) and [Spark checkpoint recovery](https://spark.apache.org/docs/4.0.3/streaming/apis-on-dataframes-and-datasets.html#recovering-from-failures-with-checkpointing).

### Did checkpoints from the previous code still work?

Yes. In a separate D-only experiment, a Java process using the build repaired in `3a3ecf9` published the same discovery twice, finished both queries and saved their state. A second JVM ran the refactored queries from `f9e4134` against that same topic, database and checkpoint tree. Both queries retained their logical IDs, changed run IDs and resumed at `[0, 2, 0]`. They advanced to `[0, 3, 0]` after one new observation. Audits moved from 1 to 2 and the count moved from 2 to 3. The test also read the actual topic metadata and found one replica on each of three partitions. [Before and after values](../benchmarks/results/scala-streaming-2026-12-14.json#L303-L400)

A third test launched the normal five-second stream and the local API on isolated ports using one replay record. A startup batch took 5.318 s against a 5 s trigger. The activity response showed both queries active, one applied audit, one window with count 1 and the correct topic. [API check](../benchmarks/results/scala-streaming-2026-12-14.json#L401-L411)

## 6. How to defend your latency numbers

**Question measured** — Once the test observes a change, how long until a MongoDB read confirms the catalogue write through its matching audit?

[StreamingLatency.scala 22–79](../scala/src/main/scala/scholarshipmap/StreamingLatency.scala#L22-L79) uses the normal five-second trigger, one excluded warm-up and three waves of ten distinct events. The monotonic timer starts beside the observation timestamp, before constructing and publishing the event. The test polls for audits, waits 25 ms between unsuccessful passes, verifies `applied=true` and the Kafka position, and checks the corresponding catalogue rows. The elapsed time includes the producer, Kafka, Spark scheduling, database work and detection overhead.

| Statistic from the 30 saved durations | Calculation in seconds | How to explain it |
|---|---|---|
| Minimum | 4.3848991 | Fastest observed sample |
| Median / p50 | (4.9236609 + 4.9313751) ÷ 2 = **4.927518** | Sort the values and average positions 15 and 16. Half the sample is on each side. |
| p95 | ceil(0.95 × 30) = position 29 → **5.5880201** | 29 of 30 finished within this time. One was slower. This is the nearest-rank method. |
| Maximum | 5.5912535 | Slowest observed sample |

I recomputed these values from [the 30 raw durations](../benchmarks/results/scala-streaming-2026-12-14.json#L110-L301) and found 30 distinct event IDs. The median describes a typical result. The p95 reveals slower cases that an average could hide. Thirty events in three waves share scheduling effects, so use the numbers as a description of this run. They cannot establish a five-second guarantee for users.

**What changed across runs?** The repaired baseline on D measured 4.322 s median and 5.057 s p95. The first isolated timing run measured 4.978 s and 5.484 s. The final run measured 4.928 s and 5.588 s. Ten of its thirty samples exceeded five seconds. These are small synthetic workloads with different trigger phases and test state. The final run was slower than the baseline. The experiment does not isolate the cause or demonstrate a speed improvement. [Run summaries](../benchmarks/results/scala-streaming-2026-12-14.json#L412)

In the final version the timing probes have a new topic, database and checkpoint. This matters because the preceding recovery test injects a timestamp twenty minutes into the future. Reusing that watermark could exclude the timing messages from analytics while still confirming the catalogue. The [December 10 results](../benchmarks/results/scala-streaming-recovery-latency.json) remain available as historical evidence.

**Three traps when presenting**

1. `processed_at` is captured at [MongoRepository.scala 100–101](../scala/src/main/scala/scholarshipmap/MongoRepository.scala#L100-L101) before the writes. The [live page](../frontend/src/components/LiveActivity.tsx#L78-L120) displays it as “حُفظ”. Subtracting `observed_at` from it would give a different measurement. The benchmark observes the audit after the writes.
2. A regular collector gives records the source scan's start time. A live interval can include scraping and verification. The test starts with synthetic records and ends before API and browser rendering.
3. The saved `producer_to_storage_seconds` value of 10.5329726 covers the first send through a completed bounded phase and checks. The 6.567 seconds in [older Scala verification](verification.md#L29-L41) and 12.846 seconds in the [historical README example](../README.md#L94) describe other runs. Quote **4.928 s median and 5.588 s p95** for the original assignment.

## 7. Where to look during questioning

| If asked to show… | Open this first | Be ready to explain |
|---|---|---|
| Where Spark starts | [Main.scala 86–94](../scala/src/main/scala/scholarshipmap/Main.scala#L86-L94), then [Streaming.scala 37–66](../scala/src/main/scala/scholarshipmap/Streaming.scala#L37-L66) | One command, one Spark session, two queries, two checkpoints. The conflict was fixed on this branch. |
| Why broken events do not stop valid traffic | [ScholarshipCatalogue.scala 14–39](../scala/src/main/scala/scholarshipmap/ScholarshipCatalogue.scala#L14-L39), [DomainSuite.scala 78–85](../scala/src/test/scala/scholarshipmap/DomainSuite.scala#L78-L85) | Validation errors are isolated. Database errors must remain visible. |
| Why the newest record survives | [MongoRepository.scala 88–137](../scala/src/main/scala/scholarshipmap/MongoRepository.scala#L88-L137), [MongoRepositorySuite.scala 57–86](../scala/src/test/scala/scholarshipmap/MongoRepositorySuite.scala#L57-L86) | Ordering, equal-time ID tie, audit written last, retry caveat. |
| Where the user sees the result | [Api.scala 331–341](../scala/src/main/scala/scholarshipmap/Api.scala#L331-L341), [source activity](../frontend/src/components/SourceActivity.tsx#L153-L175) | The API can return the latest 100 groups and the panel shows 12. Live activity lists events, so the totals may differ. |
| Whether the stream is healthy | [Streaming.scala 68–104](../scala/src/main/scala/scholarshipmap/Streaming.scala#L68-L104), [MongoRepository.scala 204–212](../scala/src/main/scala/scholarshipmap/MongoRepository.scala#L204-L212) | A recent running heartbeat with at least two active queries indicates connectivity. It cannot prove freshness, zero backlog or a measured p95. |
| How to reproduce the tests | [StreamingScenario.scala 123–190](../scala/src/main/scala/scholarshipmap/StreamingScenario.scala#L123-L190) and [the rewrite plan](spark-rewrite-plan.md) | Section 8 contains the commands. Use isolated data and keep the report for that run. |

### Quick oral exam

**Why use Kafka when you could write straight to MongoDB?** A direct write works for an import. Kafka keeps a replayable history and allows both computations to advance independently while producers continue.

**Why use Spark for a small scholarship catalogue?** For this assignment it supplies event-time grouping, incremental state and recovery that can be demonstrated. The measured workload alone does not establish a need for a cluster.

**Why five minutes and ten minutes?** They implement the diagram's chosen reporting interval and tolerance. Shorter windows give finer detail. A longer delay accepts more late data and keeps more working state. Real arrival-delay measurements would help tune either value.

**What happens when Spark is off for longer than Kafka retention?** Some required positions may have expired. Preserve the checkpoint and investigate the gap. A checkpoint cannot recreate messages that Kafka no longer holds.

**Does a failed windows query leave the catalogue running forever?** The two queries have independent data rules and progress. They share a runner. In normal mode `awaitAnyTermination` leads to cleanup of both, so a failed query can stop the pair.


## 8. How to run and explain the local setup

### Which copy am I using?

| Copy | What actually runs | Where to look |
|---|---|---|
| Public Pages site | A saved catalogue is served to the browser. The heavy pipeline runs locally when launched. | The site alone cannot demonstrate a fresh Kafka offset or a checkpoint. |
| Windows launcher | A downloaded release runs locally with its persistent state. | The launcher sets `scholarships.launcher.raw` and `scholarshipmap_launcher` and a persistent checkpoint root. See [Launch-Local.ps1](../scripts/Launch-Local.ps1#L169-L178). It follows released code. |
| Source checkout | The version currently checked out, rebuilt from Scala and frontend sources. | The default topic is `scholarships.raw`, the database is `scholarshipmap` and the checkpoint root is `data/checkpoints`. Use this task branch for the new code until it has been integrated. |
| Integration test | Synthetic inputs run through real local services. | Two separate demo namespaces are generated each run, one for recovery and lateness, another for timing. They are intentionally absent from the usual live feed. |

**How the pieces start.** On a prepared Windows machine the project uses a full Java 21 JDK to run Scala on the JVM. sbt compiles Scala and resolves Spark SQL, the Spark Kafka connector and Mongo libraries. Node.js builds the React interface. The Scala API serves that build and reads Mongo. Kafka itself is a single broker and controller in KRaft mode, so a separate ZooKeeper service is unnecessary. The normal runner starts the broker and database, initializes missing topics and indexes, then launches the streaming, collection, batch and API processes. The batch job runs every 15 minutes and is outside the purple streaming box.

### For a normal local website demo

Use a dedicated checkout on D with PowerShell 7 and Node.js 24. Run the following from its root. The first setup requires internet and can take significant disk space. [Setup-Project.ps1](../scripts/Setup-Project.ps1) downloads the local runtime and builds Scala and React. [Start-Project.ps1](../scripts/Start-Project.ps1#L13-L55) manages startup.

```powershell
.\scripts\Setup-Project.ps1
.\scripts\Start-Project.ps1
Invoke-RestMethod http://127.0.0.1:8000/api/health
.\scripts\Invoke-Scala.ps1 stats
```

Open [the local website](http://127.0.0.1:8000/) or [the live feed](http://127.0.0.1:8000/#live). The source activity panel shows window totals. The live feed lists audited events. Check `processor_connected` and the two query names under `runtime` in the stats output. A healthy API alone doesn't prove the stream is connected. The live feed may be quiet between collection cycles. The API can start successfully before either query processes input.

For subsequent starts use `.\scripts\Start-Project.ps1`. After editing Scala, explicitly run `.\scripts\Build-Scala.ps1` before a CLI demonstration to refresh the classpath. Stop the managed project with `.\scripts\Stop-Project.ps1`. Keep its database and checkpoints together. Never start a second streaming worker against the same state.

| Default port | Local role |
|---|---|
| 8000 | Website and Scala API |
| 9092 | Kafka client connections |
| 9093 | Kafka controller communication |
| 27017 | MongoDB |

### For a reproducible classroom experiment

Use an isolated, prepared D-drive test checkout and dedicated Kafka/Mongo services. Keep ordinary live data out of this exercise. With those test endpoints configured in `SM_KAFKA_BOOTSTRAP` and `SM_MONGO_URI`, use the following commands. If using the project's managed test services on a separate machine, `.\scripts\Start-LocalServices.ps1` starts Kafka and MongoDB on the defaults, so verify those ports are free before using that option.

```powershell
$env:SM_TEST_SERVICES = '1'
.\scripts\Build-Scala.ps1 -Tasks @('compile', 'writeRuntimeClasspath', 'test')
.\scripts\Invoke-Scala.ps1 integration-test
$latest = Get-ChildItem .runtime\scenarios -Recurse -Filter report.json |
    Sort-Object LastWriteTimeUtc -Descending |
    Select-Object -First 1
$result = Get-Content -Raw -LiteralPath $latest.FullName | ConvertFrom-Json
$result.status
$result.windows
$result.restart
$result.observation_to_confirmed_storage | Select-Object sample_count, median_seconds, p95_seconds
```

Check the command succeeded and the report timestamp belongs to that run. The scenario creates its own Kafka topics and Mongo indexes. It leaves its demo data and reports for inspection. The test flag enables integration cases in the Scala suites, including a real Mongo suite that creates and removes its own temporary test database. Keep the flag in your test shell. The source setup scripts use machine defaults for some caches. For the verification here, the test checkout, Java temporary directory, user home, dependency caches, Spark local directory, service data and checkpoints were directed to D.

If a process fails to start, look at `.runtime/logs` and the broker or Mongo output first. When a port is occupied, identify the existing owner before starting another copy. If Kafka has expired input that a checkpoint needs, preserve the state and investigate the gap. Removing the checkpoint can replay retained messages and change totals.

## 9. What to say when you are challenged

**What is the computation mathematically?** For a source and an event type, count eligible Kafka records with observation times greater than or equal to the window start and strictly less than the window end. Every five minutes starts another group. An update writes a new total for a changed group. The database key fixes its identity across writes.

**Why are there so few changes even though Spark runs every five seconds?** The collector detects changed records on a much slower schedule. Spark can process events quickly only after they exist. The five-second trigger neither visits external websites nor guarantees delivery in five seconds.

**Are the results exactly once?** The catalogue is designed to converge under retry. A separate Kafka delivery may still be counted by the analytics query. We have no distributed transaction covering all Mongo writes, the Spark checkpoint and Kafka.

**Can the broker prove that Mongo saved an event?** Kafka's acknowledgement covers publication. The experiment checks the applied Mongo audit at the matching Kafka position and verifies the resulting scholarship separately.

**Where is the proof of recovery?** Show the pair of query IDs and the changed run IDs, compare Kafka end and start offsets, and point to the saved count moving from two to three. That combination demonstrates both progress and state restoration.

**What would you improve next?** Collect the real distribution of event-time disorder by source before tuning the delay. Test a forced process failure midway through a write in an isolated environment. Those are extensions beyond the demonstrated clean restarts.
