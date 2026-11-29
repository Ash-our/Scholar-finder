# Reproducible evaluation

`results/scala-minhash-results.json` contains the measured Scala/JVM Spark MinHash experiment. `results/scala-streaming-scenario.json` records a passed real Kafka → Scala Spark → MongoDB scenario. The earlier `results/minhash-results.json` and `results/streaming-scenario.json` are retained historical Python results from 26 November 2026.

The MinHash experiment compares the same word-bigram Jaccard threshold against exhaustive exact pairs. Hash-table counts are 4, 8, 16 and 32; similarity thresholds are 0.65 and 0.80; random seed is 17. The collected corpus is measured separately from explicitly generated variants at 100 and 250 records. Increasing the workload does not increase the number of genuine scholarships.

Approximate timing includes Spark feature processing, vocabulary/index construction, similarity join and result transfer. Exact timing includes Scala token preparation and exhaustive comparisons. Spark startup and source loading are excluded for both. The Scala report samples actual JVM heap plus nonheap used bytes every 100 ms and records a baseline. These JMX values include the local Spark runtime, exclude native buffers/remote executors, and can miss short allocation peaks. They are neither process RSS nor isolated index memory. Signature payload is an estimate; raw UTF-8 token payload excludes object/container overhead. The report does not assume memory savings or speedup.

The `snapshots` directory freezes the evaluated input. Use the report's SHA-256 and snapshot path when reproducing a particular run. Source data was retrieved from the attributed sites on 26 November 2026. Earlier snapshots can contain earlier normalization/curation labels; benchmark features are title, provider and description, not eligibility decisions. Snapshots are historical inputs, not promises of currently open calls.

## Scala results, 29 November 2026

The Scala 2.13 / Java 21 run completed on Windows with Spark 4.0.3 and seed 17. All 30 measured rows are in the new JSON: six exhaustive reference rows and 24 MinHash rows. Selected rows below use similarity 0.65 and eight hash tables.

| Workload | Exact seconds | Spark LSH seconds | Reference pairs | TP / FP / FN |
| --- | ---: | ---: | ---: | --- |
| 50 real collected records | 0.059148 | 0.528988 | 1 | 1 / 0 / 0 |
| 100 generated variants | 0.079210 | 0.502303 | 54 | 54 / 0 / 0 |
| 250 generated variants | 0.254312 | 0.734906 | 525 | 525 / 0 / 0 |

All 24 approximate rows had zero observed false positives and false negatives on these workloads. At threshold 0.80, the real corpus has no reference/candidate pairs, so precision and recall remain null. Exact Jaccard was faster at every measured size. These small, related variants do not establish accuracy or distributed scaling for a diverse large corpus. Sequential JVM warmup and garbage collection also affect individual timings.

For the 50-record, 0.65 case, exact sampled JVM peak usage was 215,367,864 bytes (baseline 209,829,520); eight-table LSH peak was 441,982,600 bytes (baseline 379,043,888). The 3,200-byte signature payload estimate excludes the vocabulary, vectors, join and JVM/Spark runtime. The historical Python process-tree RSS and current JVM JMX memory values measure different quantities and must not be compared as a memory saving.

The Scala streaming scenario used a fresh database ending in `_scala_test_demo` and a unique `.demo` topic. It preserved two catalogue records, handled duplicate delivery and updates, quarantined invalid JSON plus an invalid source/schema envelope, and excluded one late observation from stateful metrics while retaining its catalogue row. It also checked immutable addition times, Spark SQL source snapshots, deterministic replay retries, snapshot/rate verification, replay cadence and runtime heartbeats. Initial producer-to-storage latency was 6.567 seconds in that run.

Run from the repository root with the broker and MongoDB running:

```powershell
.\scripts\Invoke-Scala.ps1 benchmark --snapshot benchmarks/snapshots/initial-50-records.jsonl --sizes '100,250' --output benchmarks/results/scala-minhash-results.json
.\scripts\Invoke-Scala.ps1 integration-test
```

Quote the comma-separated size list in PowerShell. The integration command always creates a fresh isolated namespace and retains its report under `.runtime/scenarios`. Normal Scala checkpoints use `SM_CHECKPOINT_DIR/scala/live/{catalogue,windows}`; demo checkpoints use `SM_CHECKPOINT_DIR/scala/demo/{catalogue,windows}`. Earlier Python checkpoints are retained.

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
