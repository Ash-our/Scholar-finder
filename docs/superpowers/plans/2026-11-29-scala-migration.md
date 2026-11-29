# Scala Migration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Replace all Python application/runtime code with Scala while preserving the working Arabic website and existing data, then push verified edits to the authorized GitHub repository, Ash-our/Scholar-finder.

**Architecture:** A Scala 2.13 JVM application contains the API, source adapters, Mongo persistence and Kafka/Spark jobs. Existing React consumes the same JSON endpoints. Native launchers run Java directly; Scala uses separate streaming checkpoints.

**Tech Stack:** Scala 2.13, sbt, Java 21, Spark 4.0.3, Mongo Java sync driver, Kafka Java client, ujson, Jsoup, MUnit; existing React/Leaflet.

**Spec:** `docs/scala-migration-spec.md`

## Global Constraints

- No Python requirement in default setup or runtime; keep React/TypeScript.
- Preserve existing data, checkpoints, event schema, JSON API, Arabic copy and frontend fixes.
- Real collection and streaming; no invented scholarships, timestamps or coordinates.
- Disjoint implementation ownership and fresh integrated verification.
- Push only after validation; user authorized pushing on 2026-11-29.

## Review Focus

- Existing events and metadata preserve BSON date ordering, content identity and addition times.
- Invalid JSON/profile/URL and stale event retries remain safe and return useful errors.
- Real streaming recovers from new Scala checkpoints and updates stateful windows.
- Changing source markup and multi-host locations cannot invent eligibility or place pins.
- Windows setup/launchers and final Git contents contain no machine data, secrets or Python dependency.

### Task 1: Build and migration characterization (coordinator)
- [x] Capture baseline catalogue and representative API/event/hash fixtures.
- [x] Create sbt build, portable Java launcher and shared settings.
- [x] Compile a Scala vertical slice on a separate port.

### Task 2: Domain, events and persistence
- [x] Port validation and event hashing; pin legacy fixtures.
- [x] Port Mongo ordering, cycle history, retries, server timestamps and status.
- [x] Test pure validation plus an isolated real Mongo database.

### Task 3: API, catalogue and recommendations
- [x] Port all endpoints and catalogue/matching rules with contract tests.
- [x] Serve existing frontend and safe GeoJSON/static assets.
- [x] Compare fixed-clock records/status/maps/recommendations with baseline.

### Task 4: Six real collectors
- [x] Port adapters, enrichment/ROR, reviewed curation and official verification.
- [x] Test HTML fixtures and real fetch/normalization without modifying live data.
- [x] Publish real observations through Kafka with truthful source status.

### Task 5: Scala Spark jobs
- [x] Port schema/quarantine/idempotent ingestion and watermark/window query.
- [x] Port SQL snapshot, MinHash evaluation, replay and parameter benchmark.
- [x] Run real Kafka/Mongo/Spark integration, isolated replay and benchmark.

### Task 6: Integrate, switch, review and publish
- [x] Migrate setup/start/stop/preview launchers, Docker and documentation.
- [x] Retain an ignored baseline backup and remove Python application/tools after parity passes.
- [x] Run integrated Scala suite, frontend tests/build and browser QA.
- [x] Independent review, fix material findings and prepare the verified diff for the authorized push.
