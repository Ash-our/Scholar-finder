# Verification results

The [27 December follow-up](undergraduate-review-2026-12-27.md) verified six additional undergraduate results and kept seven on hold. At 11:40 UTC the Git catalogue showed 50 verified-open undergraduate results and 121 verified-open results overall.

The [21:45 UTC undergraduate review](undergraduate-review-2026-12-26.md) followed the earlier snapshots below. It raised the number of verified-open undergraduate search results from 35 to 44 across 46 source listings.

## Catalogue and collection on 26 December 2026

The [19:34 UTC Git snapshot](https://github.com/Ash-our/Scholar-finder/blob/9df16841eedd403e39be4c592c3a770f6b48ba94/data/pages-catalogue.json) has **543 listings from 14 sources**. The local run of `npm --prefix frontend run catalogue:refresh` verified 60 more existing listings and renewed all 47 previously open listings. It preserved the original listing IDs and collection dates. The [17:37 UTC snapshot](https://github.com/Ash-our/Scholar-finder/blob/9892f104b19add5244ce17ffb329b92d1b393531/data/pages-catalogue.json) came from the [scheduled verification workflow](https://github.com/Ash-our/Scholar-finder/actions/runs/51983605064).

| Status | 17:37 UTC | 19:34 UTC |
| --- | ---: | ---: |
| Verified open | 47 | 107 |
| Upcoming | 2 | 2 |
| Unverified | 480 | 420 |
| Closed | 14 | 14 |
| Undergraduate, within verified open | 25 | 36 |

Discovery showed 529 listings. Of the 36 open listings that included a bachelor's degree, 18 were undergraduate-only. Finder and ScholarPal both list [Ulster's Salam Scholarships](https://www.ulster.ac.uk/scholarships/the-salam-scholarships). The open listings refer to 106 distinct official URLs overall and 35 at undergraduate level. Several awards can share a page, so URL counts alone cannot establish the number of distinct awards.

### Undergraduate review

The earlier snapshot had 35 unverified undergraduate listings with official links and future deadlines. Eleven gained current evidence. Nine matched a dated call or required admission step. The [Gaza scholarship](https://www.uopeople.edu/tuition-free/scholarships/gaza-scholarship/) and [Swinburne's international scholarships](https://www.swinburne.edu.au/courses/scholarships/international-scholarships/) use admission-based consideration. Neither provider published a separate scholarship deadline on the reviewed page. Their checks require another review after 1 January 2027 UTC.

The other 24 remained unverified. Reasons included a later application window, a different intake or award, a page that only confirmed admission dates, and unavailable official evidence. A separate GLOBE check returned HTTP 429 and added no verification. Check the [evidence rules](official-verification.md) before renewing any badge.

The Pages preview showed the same totals on desktop and mobile. Git publication leaves D1 and the deployed site unchanged. The [updated Pages build](pages.md#how-the-website-picks-a-catalogue) requires a one-time deployment to pick up Git refreshes.

### Reproduce the snapshot counts

Run this from the Git repository root with Node.js 24.18 or newer and the snapshot commit available locally. It checks the stored checksum and evaluates the browser's seven-day rule at the original snapshot time. Today's results can differ as evidence expires and deadlines pass.

```sh
node --input-type=module <<'JS'
import { execFileSync } from "node:child_process";
import { readReviewedCatalogue } from "./frontend/scripts/pages-catalogue.mjs";
import { savedApplicationState } from "./frontend/src/saved-application-state.ts";

const file = "9df16841eedd403e39be4c592c3a770f6b48ba94:data/pages-catalogue.json";
const { items, generated_at } = readReviewedCatalogue(
  execFileSync("git", ["show", file], { encoding: "utf8", maxBuffer: 2_000_000 }),
);
const at = Date.parse(generated_at);
const groups = Object.groupBy(items, item => savedApplicationState(item, at));
const bachelor = groups.open.filter(item => item.degrees.includes("bachelor"));
console.log(generated_at, "Listings", items.length, "Sources", new Set(items.map(item => item.source_id)).size);
for (const [state, listings] of Object.entries(groups)) console.log(state, listings.length);
console.log("Discovery", items.length - groups.closed.length);
console.log("Distinct official URLs", new Set(groups.open.map(item => item.official_url)).size);
console.log("Undergraduate URLs", new Set(bachelor.map(item => item.official_url)).size);
console.log("Undergraduate", bachelor.length, "exclusive", bachelor.filter(item => item.degrees.length === 1).length);
JS
```

### Local pipeline and builds

- The coverage update passed 206 tests. Scala passed 146 with the MongoDB and Spark suites enabled, the frontend passed 43, Pages passed 11 and the Linux launcher passed six. The optional legacy hash comparison requires a separate historical fixture.

#### Earlier pipeline and cleanup checks

- All [14 scheduled sources](data-sources.md) reported `ok`. One official check for a ScholarPal listing was deferred. Both Spark queries were active. The local stream reported **627 processed events and zero invalid events**. Updates can produce multiple events for one listing.
- The 17:59 UTC Spark SQL snapshot covered 543 listings. MinHash LSH found **58 candidate pairs** at threshold 0.65 with eight hash tables and seed 17. These pairs need review. The [controlled benchmark](../benchmarks/README.md) remains separate.
- The Linux run used Docker for MongoDB and Kafka, with the JVM workers on the host. Check `/api/sources`, `/api/insights?status=all` and `/api/scholarships?status=open&degree=bachelor&limit=1` on the running API to compare current results.
- **189 tests passed** during the cleanup. Scala passed 135 tests with `SM_TEST_SERVICES=1`, including the MongoDB and Spark suites. The frontend passed 37, Pages passed 11 and the Linux launcher passed six. The optional legacy hash comparison was skipped because its migration fixture was unavailable. The Scala build, runtime staging, frontend and Pages builds succeeded.
- Git and Docker ignore generated `.bloop/` directories and `project/metals.sbt`. The source ZIP excludes them as well. The extracted archive compiled with JDK 21 and sbt 1.13.1 using `build.sbt` and `project/build.properties`.

## Cross-source duplicate review on 26 December 2026

The [cross-source evaluation](../benchmarks/README.md#cross-source-review-26-december-2026) compared all 63,622 pairs from different sources. The exhaustive check, isolated Spark batch and local batch agreed on all 19 ID pairs and their evidence. Of these, 13 appeared to describe the same award and six need clarification. The original 58 MinHash pairs stayed unchanged. All 543 source listings remained separate.

The full run passed 156 Scala tests with Spark and MongoDB enabled, 45 frontend tests, 11 Pages checks and six Linux launcher tests. One optional historical comparison was skipped. Chromium at 1380 × 850 and 390 × 844 showed the queue in Insights, listed the two deadline conflicts first and opened the two Imperial records independently. Both the local and Pages builds passed.

### Local duplicate approval workflow

The [review queue](duplicate-review.md) loaded all 19 pairs from the current batch and prioritized the six uncertain pairs from the evaluation. Chromium opened all 12 underlying listings at both 1366 × 960 and 390 × 844. An isolated copy exercised deferral, reload, separation, reopening and approval. The resulting history had five entries after a second reopening. No decisions were submitted to the working catalogue.

The run passed 162 Scala, 47 frontend, 11 Pages and six Linux launcher tests. The optional legacy hash fixture was unavailable. Real MongoDB tests covered evidence changes, refreshes, simultaneous decisions, immutable source rows and history. Local API tests covered rejected cross-origin requests, stale submissions and missing reasons.

### Search consolidation on 26 December 2026

The [official-source review](duplicate-review.md#search-results) confirmed 15 of the 19 pairs. On an isolated copy of the 543 records, the API returned 528 results across all statuses and 514 in Explore. Reading the results and their related listings reproduced all 543 originals exactly once. Both IDs in every pair returned the corresponding source details. The exporter read all 543 listings twice and verified consistency.

Local and saved searches agreed on totals, status counts and map country summaries for 14 queries. Desktop and mobile Chromium checks covered switching between Galway’s two deadlines, Ulster’s UK cutoff in a browser set to Palestine time, independent links and keyboard selection.

## Big Data evaluation on 26 December 2026

[Recovery after a forced crash](../benchmarks/README.md#forced-driver-crash-26-december-2026) passed with intact records, recovered audit history and independent query offsets. The [watermark replay](../benchmarks/README.md#ten-minute-watermark-26-december-2026) compared four delays on 627 live observations. The [full MinHash benchmark](../benchmarks/README.md#full-catalogue-minhash-26-december-2026) matched all 58 default candidate pairs against exhaustive Jaccard on the same 543 listings.

The evaluation added three regression tests. The full run passed 138 Scala, 37 frontend, 11 Pages and six Linux tests, **192 in total**, with the same optional migration fixture skipped. The isolated Kafka, Spark and MongoDB integration scenario also passed. The production watermark and MinHash parameters stayed unchanged.

## Historical Scala migration on 29 November 2026

The application API, validation, recommendation rules, collectors, enrichment, Kafka publisher, Spark jobs, replay, benchmark and default runtime now use Scala/JVM. React/TypeScript remains the Arabic browser interface. Tracked Python application, helper and test files were removed after the compatibility checks below; an ignored local backup and Mongo export were retained for rollback. Existing Mongo data and previous checkpoints were preserved.

### Build and contract evidence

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

### Real source and streaming verification

A bounded collection into an isolated database/topic fetched **four actual listings from each of six sources**: Amideast, Scholars4dev, Finder, all four reviewed official programme seeds, ScholarPal and IEFA. All six reported `ok`, four acknowledged Kafka publications each and no errors. Scala Spark then consumed all24: **24 stored catalogue records,24 processed events, six metric windows, zero invalid events**. This is an integration sample, not a comprehensive source crawl. Collector fixture tests separately prove changed-only publishing and that failed sink acknowledgements cannot advance source hashes.

The independent real Kafka/Spark/Mongo scenario is retained in [scala-streaming-scenario.json](../benchmarks/results/scala-streaming-scenario.json). It passed:

- Duplicate idempotency and update ordering with immutable first-added time.
- Invalid JSON and schema quarantine, with deterministic transport identity.
- Late catalogue preservation while one late metric row was dropped by a ten-minute watermark over five-minute windows.
- Actual Mongo connector reads, Spark SQL output and an immutable personalized source snapshot.
- Deterministic replay retry, snapshot/rate mismatch rejection and real runtime heartbeat.

The scenario measured **6.566541 seconds** from its first producer send to stored data. This is one local run, not a guaranteed browser latency or a controlled speed comparison with the earlier implementation. Replay is restricted to both a `.demo` topic and a separate `_demo` database. Scala uses `SM_CHECKPOINT_DIR/scala/live/` or `/scala/demo/`, retaining the old checkpoints.

### Locations and probabilistic evaluation

The cache-only Scala location proposal replayed the359-record committed sample: **221 records with institution locations,355 institution placements,239 unique institution locations,191 distinct city coordinates**. It produced zero changed records, zero API requests,49 cache hits and `incomplete:false`. Reviewed ambiguities and country/host constraints remain in place. A city coordinate is not a verified campus location.

[scala-minhash-results.json](../benchmarks/results/scala-minhash-results.json) contains **30 measured rows**: six exact comparisons and24 Spark MinHash runs across50 real records and100/250 explicitly generated variants, thresholds0.65/0.80 and4/8/16/32 hash tables, seed17. It records time, sampled JVM heap+nonheap memory and precision/recall/error counts. Exact Jaccard was faster on these small workloads. Generated variants are not additional scholarships. See [benchmark methodology](../benchmarks/README.md) for memory boundaries and undefined rates.

Original frozen50-record SHA256 remains `0c403267fff3a6c8aba57994af0330041e9ac835a0dfb9885b2bdf9538102911`. Earlier Python benchmark/scenario artifacts remain unchanged and are explicitly historical.

### Browser evidence and operating limits

Browser plugin not available; installed Playwright Chrome was used. The built website served by Scala was exercised at **1360×900** and **390×844**: page identity, nonblank Arabic/RTL UI, real map tiles, initial country tags without outlines, selected-country purple border and matching filtered data, filter removal, live activity, source activity and insights navigation. JSON/GeoJSON requests returned200 JSON; no captured browser console/page errors. Screenshots were inspected. Temporary QA script, evidence and screenshots are outside the repository at `C:/Users/pc/AppData/Local/Temp/ScholarshipMapScalaQA/`.

After switching the normal site to port8000, health identified `implementation: Scala`; all four managed workers (API, collection, streaming and batch) were `java.exe`. Both streaming queries were connected, the source scheduler was running, and insights reported the Scala Spark SQL/Mongo engine. Calling the launcher again reused the managed workers. A post-switch check found all361 baseline records and no changed `added_at` or `first_streamed_at`; real collection had already increased the live total to376 at that observation. Desktop/mobile browser checks passed again against port8000.

Native fetch helpers were checked on the existing runtime, and their syntax passed; downloading/extracting every service again on a clean machine was not repeated. The optional boundary refresh command was compiled; bundled geometry was preserved. Docker configuration was migrated but **no image build or Compose startup was executed**, since the engine is absent.

This remains a local course deployment with an optional temporary HTTPS tunnel. It does not establish production scalability, complete scholarship coverage, admission probability or verified campus precision. Accounts, saved scholarships, notifications and permanent cloud hosting are outside this migration.
