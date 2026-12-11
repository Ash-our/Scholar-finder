import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { exportCatalogue } from "../export-pages-catalogue.mjs";
import { includeSourcePath } from "../pages-source-archive.mjs";
import {
  publicCatalogue,
  readPagesCatalogue,
  readReviewedCatalogue,
  repository,
  serializeCatalogue,
} from "../pages-catalogue.mjs";

const origin = "http://127.0.0.1:8000";
const source = await readFile(new URL("data/sample.jsonl", repository), "utf8");
const data = source
  .trim()
  .split(/\r?\n/)
  .slice(0, 101)
  .map((line) => JSON.parse(line));
const generatedAt = "2026-12-10T12:00:00Z";

function api(rows, transform = (result) => result) {
  let requestCount = 0;
  return async (endpoint) => {
    if (endpoint.pathname === "/api/health") {
      return {
        application: "scholarship-map",
        implementation: "Scala",
        status: "ok",
      };
    }
    if (endpoint.pathname === "/api/meta") return { mode: "live" };
    assert.equal(endpoint.pathname, "/api/scholarships");
    assert.equal(endpoint.searchParams.get("status"), "all");
    const offset = Number(endpoint.searchParams.get("offset"));
    const limit = Number(endpoint.searchParams.get("limit"));
    assert.equal(limit, 100);
    requestCount += 1;
    return transform(
      {
        total: rows.length,
        generated_at: generatedAt,
        offset,
        limit,
        items: rows.slice(offset, offset + limit),
      },
      requestCount,
    );
  };
}

test("historical snapshot converts to a public catalogue with consistent output", async () => {
  const snapshot = await readPagesCatalogue();
  assert.ok(snapshot.items.length > 0);
  assert.equal(snapshot.version, 1);
  assert.deepEqual(JSON.parse(serializeCatalogue(snapshot)), snapshot);
  const listing = snapshot.items[0];
  assert.match(listing.source_url, /^https?:\/\//);
  assert.equal(listing.description, "");
  assert.equal(listing.eligibility_text, "");
  assert.equal(listing.last_event_id, null);
});

test("export validates both full API scans and keeps only reviewed fields", async () => {
  let reads = 0;
  const snapshot = await exportCatalogue(
    origin,
    api(data, (result) => {
      reads += 1;
      return {
        ...result,
        items: result.items.map((item) => ({
          ...item,
          private_field: "discard me",
        })),
      };
    }),
  );
  assert.equal(reads, 4);
  assert.equal(snapshot.items.length, 101);
  assert.equal(snapshot.generated_at, generatedAt);
  assert.ok(snapshot.items.every((item) => !("private_field" in item)));
});

test("reviewed updates round trip and reject changes without a new checksum", () => {
  const input = publicCatalogue({
    version: 1,
    generated_at: generatedAt,
    items: data,
  });
  const reviewed = serializeCatalogue(input, { includeChecksum: true });
  assert.deepEqual(readReviewedCatalogue(reviewed), input);
  const modified = JSON.parse(reviewed);
  modified.items[0].title = "Changed after export";
  assert.throws(
    () => readReviewedCatalogue(JSON.stringify(modified)),
    /recorded SHA-256/,
  );
});

test("interleaved changes and incomplete pages fail without publishing", async () => {
  await assert.rejects(
    exportCatalogue(
      origin,
      api(data, (result, request) =>
        request === 3
          ? {
              ...result,
              items: [
                { ...result.items[0], title: "Changed" },
                ...result.items.slice(1),
              ],
            }
          : result,
      ),
    ),
    /changed during export/,
  );
  await assert.rejects(
    exportCatalogue(
      origin,
      api(data, (result, request) =>
        request === 2 ? { ...result, items: [] } : result,
      ),
    ),
    /incomplete result/,
  );
});

test("export accepts only loopback and a live Scala catalogue", async () => {
  await assert.rejects(
    exportCatalogue("https://scholar-finder.pages.dev", api(data)),
    /local Scala API/,
  );
  const read = api(data);
  await assert.rejects(
    exportCatalogue(origin, (endpoint) =>
      endpoint.pathname === "/api/meta" ? { mode: "replay" } : read(endpoint),
    ),
    /healthy local live Scala/,
  );
  await assert.rejects(
    exportCatalogue(origin, api([{ ...data[0], ingestion_mode: "test" }])),
    /Test or replay records/,
  );
});

test("unsafe source links and duplicate listing IDs fail validation", () => {
  const snapshot = { version: 1, generated_at: generatedAt };
  assert.throws(
    () =>
      publicCatalogue({
        ...snapshot,
        items: [{ ...data[0], source_url: "javascript:alert(1)" }],
      }),
    /HTTP\(S\)/,
  );
  assert.throws(
    () =>
      publicCatalogue({
        ...snapshot,
        items: [
          { ...data[0], source_url: "https://user:password@example.com" },
        ],
      }),
    /without credentials/,
  );
  assert.throws(
    () => publicCatalogue({ ...snapshot, items: [data[0], data[0]] }),
    /Duplicate listing/,
  );
});

test("preserves a legacy local-midnight deadline and an offset's instant", () => {
  const snapshot = publicCatalogue({
    version: 1,
    generated_at: generatedAt,
    items: [
      {
        ...data[0],
        deadline: "20261210",
        opens_at: "2026-12-01Z",
        official_verified_at: "2026-12-10T12:00:00+03",
      },
    ],
  });
  assert.equal(snapshot.items[0].deadline, "2026-12-10T00:00:00");
  assert.equal(snapshot.items[0].opens_at, "2026-12-01T00:00:00");
  assert.equal(
    snapshot.items[0].official_verified_at,
    "2026-12-10T12:00:00+03:00",
  );
});

test("rejects invalid browser time zones before publishing", () => {
  const snapshot = { version: 1, generated_at: generatedAt };
  assert.throws(
    () =>
      publicCatalogue({
        ...snapshot,
        items: [{ ...data[0], deadline_timezone: "Mars/Olympus" }],
      }),
    /IANA time zone/,
  );
  assert.equal(
    publicCatalogue({
      ...snapshot,
      items: [{ ...data[0], deadline_timezone: "Asia/Hebron" }],
    }).items[0].deadline_timezone,
    "Asia/Hebron",
  );
});

test("source ZIP excludes nested runtime and credential files", () => {
  for (const path of [
    "frontend/.env",
    "scripts/.env.local",
    "docs/.env.example",
    "scripts/.envrc",
    "data/.runtime/file",
    "docs/.git/config",
    "scripts/Cloudflare_API_TOKEN.txt",
    "infra/my-private-key.json",
    "infra/deploy.pem",
    "scripts/id_ed25519",
    "data/pages-catalogue.json",
  ]) {
    assert.equal(includeSourcePath(path), false, path);
  }
  for (const path of [
    ".env.example",
    "docs/pages.md",
    "scripts/Start-Project.ps1",
    "benchmarks/results/scala-streaming-scenario.json",
  ]) {
    assert.equal(includeSourcePath(path), true, path);
  }
});
