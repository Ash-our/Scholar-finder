import assert from "node:assert/strict";
import { createHash, randomBytes } from "node:crypto";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import { onRequest } from "../../../functions/api/catalogue.js";
import { saveCatalogue } from "../save-catalogue.mjs";
import { applyChecks } from "../refresh-pages-catalogue.mjs";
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
    assert.equal(endpoint.searchParams.get("view"), "listings");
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

test("a refresh can only replace reviewed evidence, preserving record identity and source facts", () => {
  const previous = publicCatalogue({ version: 1, generated_at: generatedAt, items: data });
  const start = Date.parse(generatedAt) + 3 * 86_400_000;
  const end = start + 1000;
  const update = {
    id: previous.items[0].id, official_url: "https://example.org/award",
    official_verified_at: new Date(start).toISOString(), open_evidence: "accepting_applications",
    identity_resolved: true, reported_status: "open",
  };
  const apply = changes => applyChecks(previous, changes, start, end);
  assert.equal(apply([]), previous);
  const next = apply([update]);
  assert.equal(next.generated_at, new Date(end).toISOString());
  assert.deepEqual(next.items[0], { ...previous.items[0], ...update });
  assert.deepEqual(next.items.slice(1), previous.items.slice(1));
  const closed = { ...update, reported_status: "closed", official_verified_at: null, open_evidence: null };
  assert.equal(apply([closed]).items[0].reported_status, "closed");
  assert.throws(() => apply([update, update]), /Duplicate/);
  assert.throws(() => apply([{ ...update, id: "unmapped" }]), /Unknown/);
  for (const extra of [{ cycle: "2030" }, { title: "Other" }, { fetched_at: generatedAt }, { profile: {} }]) {
    assert.throws(() => apply([{ ...update, ...extra }]), /unexpected/);
  }
  for (const time of [generatedAt, new Date(end + 1).toISOString(), null]) {
    assert.throws(() => apply([{ ...update, official_verified_at: time }]), /verification/);
  }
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

test("source ZIP excludes generated Bloop files, runtime data and credentials", () => {
  for (const path of [
    "frontend/.env",
    "scripts/.env.local",
    "docs/.env.example",
    "scripts/.envrc",
    "data/.runtime/file",
    ".bloop/root.json",
    "project/.bloop/bloop.settings.json",
    "project/metals.sbt",
    "data/catalogue.device",
    "data/saved-catalogue.json",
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
    "project/build.properties",
    "build.sbt",
    "scripts/Start-Project.ps1",
    "benchmarks/results/scala-streaming-scenario.json",
  ]) {
    assert.equal(includeSourcePath(path), true, path);
  }
});

test("closing saves locally and only approved devices can merge public data", async (t) => {
  const dir = await mkdtemp(join(tmpdir(), "catalogue-test-"));
  const db = new DatabaseSync(":memory:");
  t.after(async () => {
    db.close();
    await rm(dir, { recursive: true, force: true });
  });
  db.exec(await readFile(new URL("scripts/catalogue.sql", repository), "utf8"));
  const CATALOGUE = {
    prepare(sql) {
      const statement = db.prepare(sql);
      const query = (...values) => ({
        first: () => statement.get(...values),
        run: () => ({ meta: statement.run(...values) }),
      });
      return { ...query(), bind: query };
    },
  };
  const token = randomBytes(32).toString("hex");
  const id = createHash("sha256").update(token).digest("hex");
  const activity = {
    sources: [{
      id: "finder", name: "Finder", url: "https://example.org", adapter: true,
      last_run: { status: "ok", records: 10, verification_deferred: 1, error: "private", sink: "private" },
    }],
    streaming: { windows: [], processed_events: 26, invalid_events: 0, runtime: "private" },
  };
  const pages = (method, body) => onRequest({
    request: new Request("https://example.org/api/catalogue", {
      method, body,
      headers: { Authorization: "Bearer " + token, "Content-Type": "application/json",
        "Content-Length": String(Buffer.byteLength(body || "")) },
    }),
    env: { CATALOGUE },
  });
  let rows = data;
  const send = async (url, options) => {
    if (typeof url !== "string") {
      assert.equal(url.origin, origin);
      assert.equal(options.headers, undefined);
      return Response.json(url.pathname === "/api/sources" ? activity : await api(rows)(url));
    }
    assert.equal(url, "https://scholar-finder.pages.dev/api/catalogue");
    assert.equal(options.redirect, "error");
    assert.equal(options.headers.Authorization, "Bearer " + token);
    return pages(options.method, options.body);
  };
  const save = () => saveCatalogue(8000, dir, token, send);
  assert.deepEqual(await save(), { catalogue: "saved", device: id });
  const local = await readFile(join(dir, "saved-catalogue.json"), "utf8");
  assert.equal(JSON.parse(local).items.length, 101);
  assert.ok(!local.includes("private") && !local.includes(token));
  assert.equal((await pages("PUT", local)).status, 403);
  assert.equal((await pages("GET")).status, 204);
  db.prepare("INSERT INTO publishers VALUES (?)").run(id);
  assert.deepEqual(await save(), { catalogue: "published" });
  assert.equal((await pages("PUT", "{}")).status, 400);
  const bad = JSON.parse(local);
  bad.activity.sources[0].url = "javascript:alert(1)";
  assert.equal((await pages("PUT", JSON.stringify(bad))).status, 400);
  rows = [{ ...data[0], title: "obsolete", fetched_at: "2000-01-01", updated_at: null }];
  assert.deepEqual(await save(), { catalogue: "published" });
  const latest = await (await pages("GET")).json();
  assert.equal(latest.items.length, 101);
  assert.equal(latest.items.find(row => row.id === data[0].id).title, data[0].title);
  assert.equal(latest.activity.streaming.processed_events, 26);
  assert.equal(latest.activity.sources[0].last_run.verification_deferred, 1);
  db.exec("DELETE FROM publishers");
  assert.equal((await pages("PUT", local)).status, 403);
  assert.deepEqual(await saveCatalogue(8000, dir, token, (url, options) => {
    if (typeof url === "string") throw new Error("offline");
    return send(url, options);
  }), { catalogue: "pending" });
});
