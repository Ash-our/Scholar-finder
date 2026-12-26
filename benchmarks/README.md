# Reproducible evaluation

`results/scala-minhash-results.json` contains the measured Scala/JVM Spark MinHash experiment. `results/scala-streaming-scenario.json` records a passed real Kafka → Scala Spark → MongoDB scenario. The earlier `results/minhash-results.json` and `results/streaming-scenario.json` are retained historical Python results from 26 November 2026.

The MinHash experiment compares the same word-bigram Jaccard threshold against exhaustive exact pairs. Hash-table counts are 4, 8, 16 and 32; similarity thresholds are 0.65 and 0.80; random seed is 17. The collected corpus is measured separately from explicitly generated variants at 100 and 250 records. Increasing the workload does not increase the number of genuine scholarships.

Approximate timing includes Spark feature processing, vocabulary/index construction, similarity join and result transfer. Exact timing includes Scala token preparation and exhaustive comparisons. Spark startup and source loading are excluded for both. The Scala report samples actual JVM heap plus nonheap used bytes every 100 ms and records a baseline. These JMX values include the local Spark runtime, exclude native buffers/remote executors, and can miss short allocation peaks. They are neither process RSS nor isolated index memory. Signature payload is an estimate; raw UTF-8 token payload excludes object/container overhead. The report does not assume memory savings or speedup.

The `snapshots` directory freezes the evaluated input. Use the report's SHA-256 and snapshot path when reproducing a particular run. The initial 50-record sample was retrieved on 26 November 2026. Earlier snapshots can contain earlier normalization/curation labels; benchmark features are title, provider and description, not eligibility decisions. Snapshots are historical inputs, not promises of currently open calls.

## Cross-source review, 26 December 2026

Spark flagged **19 pairs across sources** on 543 listings from 14 sources. The [review notes](snapshots/cross-source-review-2026-12-26.tsv) identify 13 likely matches and six uncertain cases among those 19. No listing was merged. The [recorded results](results/scala-cross-source-543-2026-12-26.json) include the IDs, evidence and input checksums.

| Candidate rule | Cross-source pairs | Likely | Different | Uncertain |
| --- | ---: | ---: | ---: | ---: |
| Existing MinHash at 0.65 | 0 | 0 | 0 | 0 |
| Identical non-empty official URL | 11 | 6 | 0 | 5 |
| New cross-source review | 19 | 13 | 0 | 6 |

The local batch reproduced all 58 original MinHash pair IDs. All 58 were within one source. Spark now also groups records by normalized award link, provider with cycle year or closing day, and website with closing day. Each pair is evaluated once even when it shares several keys. The [matching rules](../scala/src/main/scala/scholarshipmap/CrossSource.scala) require title evidence and reject conflicting explicit years, seasons, months and disjoint degree tracks. Missing cycles remain unknown. A shared provider alone cannot establish a match.

- Twelve pairs shared a normalized link, including Imperial’s President’s PhD scholarship with and without a trailing slash. The two deadlines differed. Galway also had conflicting deadlines. Both appear first for review.
- Five pairs shared a programme name, website and closing day across different URLs. Two others matched by title, provider and timing. Examples include the Amideast Hope Fund and DTU tuition fee waivers.
- The 34 hand-reviewed pairs include all 19 flags, 12 distinct lookalikes and three further ambiguous cases. Likely matches share a named award and supporting timing evidence. Different awards include KAIST's undergraduate and graduate tracks. Missing intake evidence, conflicting rounds or a broad programme page paired with a specific waiver can leave identity unresolved. For example, the two Bseisu Cambridge listings lacked a shared date and were left out.
- These judgments use the saved listings and were made during development. The sample is deliberately selected. It cannot estimate catalogue-wide precision or recall. Exhaustive comparison checks that grouping preserves the rule's output across all 63,622 cross-source pairs. It does not validate scholarship identity.

The local Insights page shows up to 20 examples from the full Spark snapshot through `data.cross_source_review` in `/api/insights`, independent of search filters. To retrieve every pair, filter MongoDB's `cross_source_candidates` by `run_id` equal to the latest `snapshot_run_id`. Keep the two detectors' counts separate because a pair could qualify for both on future inputs. The [local review workflow](../docs/duplicate-review.md) uses the full candidate collection and puts the six uncertain pairs first. The static Git catalogue has no Spark review queue.

### Reproduce the cross-source comparison

Run the [evaluation](../scala/src/test/scala/scholarshipmap/CrossSourceEvaluation.scala) from a Git checkout with the recorded input commit. It runs Spark locally without MongoDB. The eight matching fields of all 543 Git records agreed with the local Spark snapshot. The comparison uses the saved MinHash IDs, which were computed with the fuller local descriptions.

```sh
work=$(mktemp -d)
git show 9df16841eedd403e39be4c592c3a770f6b48ba94:data/pages-catalogue.json > "$work/catalogue.json"
SPARK_LOCAL_IP=127.0.0.1 sbt "Test / runMain scholarshipmap.CrossSourceEvaluation $work/catalogue.json $work/results.json"
cmp "$work/results.json" benchmarks/results/scala-cross-source-543-2026-12-26.json
```

## Full catalogue MinHash, 26 December 2026

**Keep eight tables and the 0.65 threshold for candidate review.** On 543 listings, this configuration found all 58 reference pairs on every run. The live batch contained exactly the same 58 ID pairs. Four tables missed one pair each time. Sixteen and 32 tables took longer without finding more pairs. Exact Jaccard was faster here. The reference measures similarity under this token rule. It cannot establish which scholarship calls are genuinely identical.

[Measurements](results/scala-minhash-543-2026-12-26.json) · [Frozen token sets](snapshots/minhash-543-2026-12-26.jsonl) · [Benchmark runner](../scala/src/test/scala/scholarshipmap/CatalogueBenchmark.scala) · [Independent reference check](../scala/src/test/scala/scholarshipmap/CatalogueBenchmarkSuite.scala)

The input came from the completed local Spark SQL snapshot at 18:29:55 UTC. Its 543 distinct IDs across 14 sources matched the Git fallback. The benchmark used all 541 available descriptions alongside titles and providers. It compared **147,153 unordered pairs** using a vocabulary of 16,312 tokens. No generated variants were included.

| Method | Pairs at 0.65 | Recall | Median seconds at 0.65 | Pairs at 0.80 | Recall | Median seconds at 0.80 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Exact Jaccard | 58 | Reference | 0.753 | 7 | Reference | 0.675 |
| MinHash, 4 tables | 57 | 98.28% | 0.835 | 7 | 100.00% | 0.700 |
| MinHash, 8 tables | 58 | 100.00% | 0.837 | 7 | 100.00% | 0.755 |
| MinHash, 16 tables | 58 | 100.00% | 1.176 | 7 | 100.00% | 1.135 |
| MinHash, 32 tables | 58 | 100.00% | 1.540 | 7 | 100.00% | 1.495 |

All approximate runs had zero false positives after exact candidate filtering. The higher threshold defines a smaller reference set of seven pairs. The table shows medians of three measured repetitions after one excluded warm-up, all in one JVM, with seed 17, Spark 4.0.3 `local[2]` and JDK 21. Timings include feature preparation and collecting the output. Each repetition runs exact first, then the table counts in ascending order. The eight-table results at 0.65 ranged from 0.813 to 0.842 seconds. JVM warm-up, garbage collection, background workloads and fixed execution order limit small timing comparisons. Spark also warned about serialized tasks above 1,000 KiB. The measurements describe local execution only.

The JSON includes every iteration, the source and token SHA-256 digests, the actual batch candidate IDs and sampled JVM memory. Each frozen row stores a listing ID and a set of integer vocabulary IDs. This preserves intersections and unions without republishing source descriptions. Run `sbt 'testOnly scholarshipmap.CatalogueBenchmarkSuite'` to recompute both exact reference sets and check the report offline.

To repeat the full timed experiment against the same catalogue, use the local MongoDB containing the full descriptions and a completed batch with matching IDs. Run from the repository root on Linux. The example uses the Compose port.

```sh
export SM_MONGO_URI=mongodb://127.0.0.1:27018 SPARK_LOCAL_IP=127.0.0.1
sbt 'Test/compile' writeRuntimeClasspath
java -Xmx1850m -XX:ActiveProcessorCount=4 @infra/jvm.options -Duser.timezone=UTC \
  -cp "target/scala-2.13/test-classes:$(cat target/runtime-classpath.txt)" scholarshipmap.CatalogueBenchmark
```

The runner reads one materialization and writes to a new `.runtime/minhash-*/` directory. Compare `input_sha256` and `tokens_sha256` before comparing timings. Git's public listing export omits descriptions and would change the features.

## Scala results, 29 November 2026

The Scala 2.13 / Java 21 run completed on Windows with Spark 4.0.3 and seed 17. All 30 measured rows are in the new JSON: six exhaustive reference rows and 24 MinHash rows. Selected rows below use similarity 0.65 and eight hash tables.

| Workload | Exact seconds | Spark LSH seconds | Reference pairs | TP / FP / FN |
| --- | ---: | ---: | ---: | --- |
| 50 real collected records | 0.059148 | 0.528988 | 1 | 1 / 0 / 0 |
| 100 generated variants | 0.079210 | 0.502303 | 54 | 54 / 0 / 0 |
| 250 generated variants | 0.254312 | 0.734906 | 525 | 525 / 0 / 0 |

All 24 approximate rows had zero observed false positives and false negatives on these workloads. At threshold 0.80, the real corpus has no reference/candidate pairs, so precision and recall remain null. Exact Jaccard was faster at every measured size. These small, related variants do not establish accuracy or distributed scaling for a diverse large corpus. Sequential JVM warmup and garbage collection also affect individual timings.

For the 50-record, 0.65 case, exact sampled JVM peak usage was 215,367,864 bytes (baseline 209,829,520); eight-table LSH peak was 441,982,600 bytes (baseline 379,043,888). The 3,200-byte signature payload estimate excludes the vocabulary, vectors, join and JVM/Spark runtime. The historical Python process-tree RSS and current JVM JMX memory values measure different quantities and must not be compared as a memory saving.

## Ten-minute watermark, 26 December 2026

**Keep ten minutes for now.** The local checkpoint history covers about 96 minutes on one day. Five minutes also retained every observed event in this sample. At ten minutes Spark kept the eight-minute-late control and needed two more peak state rows on the measured trace. Recheck after several collection cycles and outages before tightening the delay.

[Measured trace](snapshots/windows-2026-12-26.jsonl) · [Replay results and per-source lags](results/scala-watermark-2026-12-26.json) · [Capture](../scala/src/test/scala/scholarshipmap/WatermarkTrace.scala) · [Evaluation](../scala/src/test/scala/scholarshipmap/WatermarkEvaluation.scala)

The trace covers **627 live deliveries** from 14 sources. Every Kafka position in the three committed partition ranges matched a MongoDB audit. All 26 stored window totals matched the ten-minute calculation. Each line contains the batch's input and next watermarks in UTC milliseconds, exclusive partition end offsets and tuples of source, event type and observation time. No scholarship text is needed.

Lag is the positive difference between the greatest observation timestamp in preceding batches and this observation's timestamp, with zero for events at or ahead of it. No ordering is assumed within a batch. **400 Finder** observations trailed by 308.477 seconds and **80 IEFA** observations by 44.686 seconds. The other 147 had zero lag. The collector timestamps a source run at its start, so many rows share one delay. These values measure event-time disorder, separate from database write latency.

| Delay | Observations counted | Excluded | Peak state rows | Groups written |
| --- | ---: | ---: | ---: | ---: |
| 3 | 227 | 400 | 14 | 25 |
| 5 | 627 | 0 | 14 | 26 |
| 10 | 627 | 0 | 16 | 26 |
| 15 | 627 | 0 | 16 | 26 |

The replay used the production five-minute aggregation with fresh checkpoints. A file per batch preserved all 86 batch boundaries, including 27 idle batches represented by a placeholder filtered before aggregation. Spark reported 12 dropped partial aggregates at three minutes. These represented 400 Finder observations. The table uses input count minus the sum of final window totals. Peak state rows count active groups. They do not measure memory usage.

[Apache Spark 4.0.3](https://github.com/apache/spark/blob/v4.0.3/sql/core/src/main/scala/org/apache/spark/sql/execution/streaming/WatermarkPropagator.scala#L264-L270) uses the preceding batch's input watermark to classify late events and the current one to evict state. A window ending at or before the late-event cutoff is excluded. In a separate control, an observation in the window ending at 12:10 UTC counted before the cutoff advanced, then the same timestamp in another group was excluded once the cutoff reached 12:10. The ten-minute setting also counted an observation 10 minutes 30 seconds behind the latest event because its window ended at 12:15. Only fifteen minutes retained the fourteen-minute control. All four settings rejected the forty-minute control. The independent catalogue query does not filter late records.

After running `sbt 'Test/compile' writeRuntimeClasspath`, reproduce the comparison from the repository root on Linux without Kafka or MongoDB. Use a new output filename each time.

```sh
export SPARK_LOCAL_IP=127.0.0.1
java -Xmx1850m -XX:ActiveProcessorCount=4 @infra/jvm.options -Duser.timezone=UTC \
  -cp "target/scala-2.13/test-classes:$(cat target/runtime-classpath.txt)" scholarshipmap.WatermarkEvaluation \
  benchmarks/snapshots/windows-2026-12-26.jsonl .runtime/watermark.json
```

For a new local capture, point `SM_CHECKPOINT_DIR`, `SM_MONGO_URI`, `SM_MONGO_DATABASE` and `SM_KAFKA_TOPIC` at the same stable run. Invoke `scholarshipmap.WatermarkTrace` with one new output path on the same classpath. Capture requires complete checkpoints from batch zero and one live audit per position. Gaps, duplicate positions or concurrent advancement invalidate the sample. The replay uses Spark's recent progress history and accepts fewer than 100 batches.

## Forced driver crash, 26 December 2026

[CrashRecovery](../scala/src/test/scala/scholarshipmap/CrashRecovery.scala) ran against real Kafka, Spark 4.0.3 and MongoDB with three synthetic events. The [report](results/scala-crash-2026-12-26.json) records the checkpoint IDs, run IDs, input ranges and sink checks. A supervisor forcibly stopped its own child JVM after MongoDB acknowledged the second listing and before the audit write. The catalogue had an offset log for batch 1 but no commit. The independent window query had committed both observations.

| Phase | Catalogue next offset | Windows next offset | Stored listings | Audits | Window total |
| --- | ---: | ---: | ---: | ---: | ---: |
| Seed committed | 1 | 1 | 1 | 1 | 1 |
| Child terminated (exit 137) | 1 | 2 | 2 | 1 | 2 |
| Restart and backlog drained | 3 | 3 | 3 | 3 | 3 |

Both queries kept their IDs and acquired new run IDs. On partition 2 the catalogue retried offset 1, then read offset 2, which arrived during downtime. The window query resumed at offset 2. The restored audit for offset 1 has `applied=false` because the retry left the already stored row untouched. The original timestamps survived. Starting the replacement driver, draining and stopping took 5.93 seconds in this run. This covers one interruption point with intact Kafka retention, MongoDB and checkpoint storage.

To repeat from the repository root on Linux with JDK 21, sbt and local Kafka and MongoDB, set the endpoints to the test services. The example uses the Compose ports. The test creates a unique demo topic, database and checkpoint directory. It writes its report under `.runtime/scenarios/crash-*/`.

```sh
export SM_TEST_SERVICES=1 SPARK_LOCAL_IP=127.0.0.1
export SM_KAFKA_BOOTSTRAP=127.0.0.1:19092 SM_MONGO_URI=mongodb://127.0.0.1:27018
sbt 'Test/compile' writeRuntimeClasspath
java -Xmx1850m -XX:ActiveProcessorCount=4 @infra/jvm.options -Duser.timezone=UTC \
  -cp "target/scala-2.13/test-classes:$(cat target/runtime-classpath.txt)" scholarshipmap.CrashRecovery
```

## Scala streaming checks

The integration uses a unique `.demo` Kafka topic, a fresh MongoDB database ending in `_scala_test_demo`, and its own Spark checkpoint directory. It checks duplicate delivery, updates, invalid-event quarantine, late data, immutable addition times, Spark SQL snapshots, replay retries and runtime heartbeats. The historical first-send-to-completed-run timer was 6.567 seconds on 29 November. The current report includes a separate sample-based latency measurement.

On 10 December 2026, the isolated run passed with 30 observations, a median of **4.413 seconds**, and a p95 of **4.966 seconds**. Both Spark queries resumed from their saved Kafka positions and the window count advanced from two to three. [Recovery and latency report](results/scala-streaming-recovery-latency.json)

- **Latency.** After one warm-up event, the scenario publishes 30 synthetic observations in three waves of ten. Each sample runs from the observation timestamp to the first MongoDB read that confirms an applied audit for the event at its Kafka position. The repository writes that audit after the catalogue writes. The scenario also confirms the corresponding catalogue rows and reports each sample, the count, the median, and nearest-rank p95. The 25 ms polling interval and the MongoDB read add confirmation delay. These results describe the tested local workload.
- **Restart.** The scenario stops Spark and creates a new Spark context with the same topic, database and checkpoints. Both streaming queries must retain their checkpoint IDs, start new runs from their previous Kafka end offsets, and consume one new message. The original MongoDB audit remains identical and exactly one new audit appears. The new event increases the same analytics window count from two to three.
- **Windows, watermark and duplicates.** Five-minute windows group records by their observation time, source and event type. The ten-minute event-time watermark advances with the latest event time Spark has processed. Spark can exclude a sufficiently late observation from window metrics while the independent catalogue query still saves it. The catalogue keeps one audit per event ID. The analytics query counts valid Kafka deliveries, so two deliveries of the same event contribute twice to a window.

Run from the repository root with the broker and MongoDB running:

```powershell
.\scripts\Invoke-Scala.ps1 benchmark --snapshot benchmarks/snapshots/initial-50-records.jsonl --sizes '100,250' --output benchmarks/results/scala-minhash-results.json
.\scripts\Invoke-Scala.ps1 integration-test
```

Quote the comma-separated size list in PowerShell. Each integration run saves `.runtime/scenarios/scala-<run-id>/report.json` together with its own catalogue and windows checkpoint directories. Normal Scala checkpoints use `SM_CHECKPOINT_DIR/scala/live/{catalogue,windows}`, and standard replay checkpoints use `SM_CHECKPOINT_DIR/scala/demo/{catalogue,windows}`. Earlier Python checkpoints are retained.

## Historical Python results, 26 November 2026

Run completed26 November2026 on Windows, Spark4.0.3, seed17. Selected rows below use similarity0.65 and8 hash tables; the JSON contains all30 rows, including thresholds0.65/0.80 and4/8/16/32 tables.

| Workload | Exact seconds | Spark LSH seconds | Reference pairs | TP / FP / FN |
| --- | ---: | ---: | ---: | --- |
|50 real collected records |0.021591 |11.613753 |1 |1 /0 /0 |
|100 generated variants |0.047517 |11.462345 |54 |54 /0 /0 |
|250 generated variants |0.232634 |11.572692 |525 |525 /0 /0 |

All24 approximate result rows had no observed errors on these workloads. The real corpus has no reference pairs at0.80, so its precision/recall are null rather than an invented perfect score. Small, closely related generated variants are not proof of accuracy on a diverse large corpus. Exact Jaccard was faster at every measured size; Spark startup/distributed-operation overhead dominates this experiment.

For the50-record0.65 case: exact observed process-tree peak RSS454,447,104 bytes (baseline454,385,664);8-table LSH peak1,010,216,960 (baseline694,833,152). The LSH signature payload estimate is3,200 bytes, excluding Spark, JVM, vocabulary, vectors, Python objects and joins; it is **not** a measured total-memory saving. Shared-JVM warmup/caching and process baselines differ across sequential trials, so raw RSS differences should not be treated as isolated index measurements.

Frozen source SHA-256: `0c403267fff3a6c8aba57994af0330041e9ac835a0dfb9885b2bdf9538102911`.

The historical Python report measures process-tree RSS and Python allocation estimates. Its original timings, JSON and source snapshot remain unchanged; the default runtime and reproduction commands now use Scala.


## Scala MinHash analysis (11 Dec 2026)

The reproducible analysis output is stored separately from the earlier benchmark reports:

- `results/scala-minhash-analysis.json`: complete raw measurements.
- `results/scala-minhash-analysis.csv`: all measurements in tabular form.
- `results/scala-minhash-summary.csv`: threshold 0.65 comparison by workload and hash-table count.
- `results/minhash-runtime.svg`: end-to-end runtime comparison.
- `results/minhash-recall.svg`: recall comparison.
- `results/minhash-memory.svg`: sampled JVM memory delta comparison.

The run uses the 50-record collected snapshot and generated variants of 100, 250, 500 and 1,000 records. Generated records are derived copies of collected records with modified IDs and added description text; they are synthetic benchmark variants, not additional real scholarships.

MinHash was evaluated with 4, 8, 16 and 32 hash tables, seed 17, and similarity thresholds 0.65 and 0.80. Final candidates were checked using exact Jaccard at the same threshold. In this run, the tested workloads reported no observed false positives or false negatives. This is an observation about these datasets, not a guarantee for arbitrary data.

The results show the practical overhead of Spark on small inputs. At threshold 0.65, exact Jaccard was faster on the 100- and 250-record generated workloads; MinHash with 4 tables was faster on the 500- and 1,000-record variants. Increasing the number of hash tables increased runtime substantially in the larger tests. Therefore, MinHash is not automatically faster: its benefit depends on corpus size, similarity distribution, and parameter choice.

Memory values are sampled JVM heap plus non-heap usage every 100 ms. The reported delta is sampled peak minus baseline, not isolated algorithm memory or process RSS. Short peaks, native allocations and remote executor memory may not be captured. Signature payload is an estimate, not measured total memory.

Timing is end-to-end from raw workload records to collected pairs. Exact timing includes token preparation and exhaustive pair enumeration. MinHash timing includes DataFrame construction, Spark feature preparation, CountVectorizer, MinHash indexing, similarity join and collection. Spark startup and source loading are excluded.
