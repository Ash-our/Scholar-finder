# Verification — Scala migration, 29 November 2026

The application API, validation, recommendation rules, collectors, enrichment, Kafka publisher, Spark jobs, replay, benchmark and default runtime now use Scala/JVM. React/TypeScript remains the Arabic browser interface. Tracked Python application, helper and test files were removed after the compatibility checks below; an ignored local backup and Mongo export were retained for rollback. Existing Mongo data and previous checkpoints were preserved.

## Build and contract evidence

Executed on Windows 11 with a full Temurin Java21 JDK, Scala2.13.16, sbt1.13.1, Spark4.0.3, Kafka3.9.1 and MongoDB8.0.38. The sbt build pins direct dependency versions; the launcher is SHA256 pinned. Native services stay inside the ignored project runtime.

```powershell
$env:SM_TEST_SERVICES='1'
.\scripts\Build-Scala.ps1 -Tasks @('compile','writeRuntimeClasspath','test','stageRuntime')
Remove-Item Env:SM_TEST_SERVICES
cd frontend
npm test
npm run build -- --emptyOutDir false
```

Observed: **90 Scala tests passed**, including isolated real Mongo tests; **11 frontend tests passed**, TypeScript and production Vite build passed. The staged JVM runtime built successfully. All PowerShell files parsed successfully.

Migration characterization also used an ignored, fixed baseline captured before the switch:

- All **361 existing records** retained the same normalized data, content SHA256 and event identity as the earlier implementation. This includes Unicode, floating point values, offset timestamps and existing source URLs with quoted paths.
- Nine complete fixed-clock API cases over those361 records matched the old catalogue, map, filter, ordering and recommendation results. Timestamp strings were compared by equivalent UTC instants where spelling differed.
- `ApiTest` automatically runs the local API capture if `.runtime/scala-migration/api-parity.json` exists. `EventsSuite` accepts `SM_LEGACY_HASH_FIXTURES` for the captured361-record corpus. These optional migration captures are local and are absent from a fresh clone; normal tests include portable inline regression cases.
- Real Mongo tests cover validation, metadata ownership, immutable `added_at`, import-to-live transition, ordering/ties, duplicate retry, cycle retention, replay isolation and recovery after an audit-write failure.

Independent review found and corrected two migration regressions: the country GeoJSON route must serve the actual Vite output, and every accepted basic/date-with-Z source date must remain usable in catalogue projection. HTTP tests now use the real `frontend/dist/data/` layout, including the896727-byte world asset; date expiry, opening and sorting have regressions.

## Real source and streaming verification

A bounded collection into an isolated database/topic fetched **four actual listings from each of six sources**: Amideast, Scholars4dev, Finder, all four reviewed official programme seeds, ScholarPal and IEFA. All six reported `ok`, four acknowledged Kafka publications each and no errors. Scala Spark then consumed all24: **24 stored catalogue records,24 processed events, six metric windows, zero invalid events**. This is an integration sample, not a comprehensive source crawl. Collector fixture tests separately prove changed-only publishing and that failed sink acknowledgements cannot advance source hashes.

The independent real Kafka/Spark/Mongo scenario is retained in [scala-streaming-scenario.json](../benchmarks/results/scala-streaming-scenario.json). It passed:

- Duplicate idempotency and update ordering with immutable first-added time.
- Invalid JSON and schema quarantine, with deterministic transport identity.
- Late catalogue preservation while one late metric row was dropped by a ten-minute watermark over five-minute windows.
- Actual Mongo connector reads, Spark SQL output and an immutable personalized source snapshot.
- Deterministic replay retry, snapshot/rate mismatch rejection and real runtime heartbeat.

The scenario measured **6.566541 seconds** from its first producer send to stored data. This is one local run, not a guaranteed browser latency or a controlled speed comparison with the earlier implementation. Replay is restricted to both a `.demo` topic and a separate `_demo` database. Scala uses `SM_CHECKPOINT_DIR/scala/live/` or `/scala/demo/`, retaining the old checkpoints.

## Locations and probabilistic evaluation

The cache-only Scala location proposal replayed the359-record committed sample: **221 records with institution locations,355 institution placements,239 unique institution locations,191 distinct city coordinates**. It produced zero changed records, zero API requests,49 cache hits and `incomplete:false`. Reviewed ambiguities and country/host constraints remain in place. A city coordinate is not a verified campus location.

[scala-minhash-results.json](../benchmarks/results/scala-minhash-results.json) contains **30 measured rows**: six exact comparisons and24 Spark MinHash runs across50 real records and100/250 explicitly generated variants, thresholds0.65/0.80 and4/8/16/32 hash tables, seed17. It records time, sampled JVM heap+nonheap memory and precision/recall/error counts. Exact Jaccard was faster on these small workloads. Generated variants are not additional scholarships. See [benchmark methodology](../benchmarks/README.md) for memory boundaries and undefined rates.

Original frozen50-record SHA256 remains `0c403267fff3a6c8aba57994af0330041e9ac835a0dfb9885b2bdf9538102911`. Earlier Python benchmark/scenario artifacts remain unchanged and are explicitly historical.

## Browser evidence and operating limits

Browser plugin not available; installed Playwright Chrome was used. The built website served by Scala was exercised at **1360×900** and **390×844**: page identity, nonblank Arabic/RTL UI, real map tiles, initial country tags without outlines, selected-country purple border and matching filtered data, filter removal, live activity, source activity and insights navigation. JSON/GeoJSON requests returned200 JSON; no captured browser console/page errors. Screenshots were inspected. Temporary QA script, evidence and screenshots are outside the repository at `C:/Users/pc/AppData/Local/Temp/ScholarshipMapScalaQA/`.

After switching the normal site to port8000, health identified `implementation: Scala`; all four managed workers (API, collection, streaming and batch) were `java.exe`. Both streaming queries were connected, the source scheduler was running, and insights reported the Scala Spark SQL/Mongo engine. Calling the launcher again reused the managed workers. A post-switch check found all361 baseline records and no changed `added_at` or `first_streamed_at`; real collection had already increased the live total to376 at that observation. Desktop/mobile browser checks passed again against port8000.

Native fetch helpers were checked on the existing runtime, and their syntax passed; downloading/extracting every service again on a clean machine was not repeated. The optional boundary refresh command was compiled; bundled geometry was preserved. Docker configuration was migrated but **no image build or Compose startup was executed**, since the engine is absent.

This remains a local course deployment with an optional temporary HTTPS tunnel. It does not establish production scalability, complete scholarship coverage, admission probability or verified campus precision. Accounts, saved scholarships, notifications and permanent cloud hosting are outside this migration.
