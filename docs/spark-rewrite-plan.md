# Scholar Finder • Streaming implementation plan

**Completed on the local task branch.** See the [illustrated guide](../output/pdf/scholar-finder-streaming.pdf), [study report](spark-streaming-report.md), [interactive example](spark-walkthrough.html) and [recorded verification](../benchmarks/results/scala-streaming-simplified-2026-12-14.json). The checks below passed for the two streaming queries. One optional historical migration test lacked an external fixture. Abrupt hardware or process failure testing remains an extension.

**14 December 2026 · Revised around the team diagram.** Use one Scala application. Each red box has a clear responsibility, and the two Spark paths can be read side by side. Keep decoding, health reporting and testing helpers next to the work they support. Avoid additional processes, network APIs and one-method services.

## Boundaries

| Diagram | Responsibility | Preserve |
|---|---|---|
| Kafka | Use the existing Kafka transport for topic setup, producer acknowledgement and the stream input. Check the actual broker in an isolated run. | Raw topic, three partitions on creation, one local replica, idempotent sends with `acks=all`. Existing topics stay intact. |
| Spark Structured Streaming | Keep lifecycle and shared validation in `Streaming`. Give the two named paths their own cohesive modules, `ScholarshipCatalogue` and `ObservationWindows`. | Five-second trigger, independent queries and stable names, title handling, invalid-message quarantine, event IDs and upsert order. |
| Checkpoints | Keep path selection with the query setup. Check progress and state independently for each query. | Existing live and demo paths, Kafka offsets, grouping keys, state types and UTC formatting. |
| Collectors, shared | Test the change-detection and acknowledgement handoff. Touch only that boundary if required. | Source adapters, selection, enrichment, validation, university locations and collection schedule. |

Leave shared MongoDB business rules, API, Spark SQL and MinHash, frontend, hosting and release tooling alone. Use the existing database contract. Keep the scenario's existing regression checks for neighboring components.

## Work order and commit boundaries

1. **Integrate safely.** Fast-forward from the latest main. Inspect upstream changes and keep colleagues' additions. Resolve any remaining Kafka entry-point conflict by retaining the existing transport delegation. Compile the baseline on D and record a pre-change checkpoint in its own test namespace.
2. **Kafka and recovery.** Verify missing topics, producer settings, delivery acknowledgements, replay isolation and live/demo checkpoint selection. Centralize settings already shared by producers. Use a dedicated test broker, database and checkpoint root. Never reset the real broker or remove checkpoints.
3. **Spark paths.** Separate catalogue ingestion from observation aggregation. Both paths use the same validation and normalized event time. The catalogue remains independent of watermarks. Keep the stable retry key for invalid input and allow database errors to propagate. Preserve the existing public entry points and Mongo keys.
4. **Proof.** Keep the scenario as one test story with named phases. Cover equivalent time formats, window boundaries, eligible out-of-order data, separate sources and event types, expired windows, duplicate deliveries, restart and latency. Give latency probes fresh state after synthetic future timestamps. Compare a checkpoint from the baseline with the new runner. Save a dated, sanitized result without overwriting historical experiments.
5. **Explain.** Deliver an updated walkthrough and a study report with the actual commands, machine requirements, observed results, failure limits and examiner questions. Compare the final changed paths against the base revision before handoff.

## Why five minutes and ten minutes?

A five-minute tumbling window gives one short reporting interval per source and event type. A ten-minute event-time delay allows two reporting intervals of disorder, including slower sources and transient publication delays. Longer delays hold more groups in Spark and shorter delays risk excluding more late arrivals. This is the diagram's design choice. The earlier 30 storage probes measure another quantity and cannot establish that ten minutes is optimal. Test both sides of the rule with synthetic event times and describe how to tune it from observed lateness. A quiet clock or a late arrival by itself does not advance the watermark.

## Acceptance

- Build from source on D. Use dedicated local service ports and storage, with no live project or external collectors running for the tests.
- Verify Kafka settings and the collector's failed-ack behavior. Distinguish a producer retry from two separate publishes.
- Verify a duplicate yields one scholarship and one audit but two counted deliveries. Malformed and mismatched messages go only to quarantine.
- Observe one open window increase with late input. Advance the watermark in another batch. A very late new scholarship must be saved while its old analytics group stays absent.
- Resume both queries at their previous end offsets with new run IDs and restored state. Verify a 2 → 3 count after restart, including an upgrade from the baseline where feasible.
- Confirm one excluded warm-up and 30 distinct measured events with matching Kafka positions and catalogue writes. Recompute median and nearest-rank p95 from raw data. Record limitations separately from measured facts.
- Stop only temporary test services. Keep reviewable commits on the task branch and leave shared main untouched.
