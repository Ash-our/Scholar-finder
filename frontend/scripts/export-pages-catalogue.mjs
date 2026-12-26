import { randomUUID } from "node:crypto";
import { rename, rm, writeFile } from "node:fs/promises";
import { pathToFileURL } from "node:url";
import {
  maxAssetBytes,
  publicCatalogue,
  readPagesCatalogue,
  reviewedFile,
  serializeCatalogue,
} from "./pages-catalogue.mjs";

const pageSize = 100;

function localApi(address) {
  const origin = new URL(address);
  if (
    !["http:", "https:"].includes(origin.protocol) ||
    !["localhost", "127.0.0.1", "[::1]"].includes(origin.hostname) ||
    origin.username ||
    origin.password ||
    origin.pathname !== "/" ||
    origin.search ||
    origin.hash
  ) {
    throw new Error(
      "Provide the origin of a local Scala API, such as http://127.0.0.1:8000",
    );
  }
  return origin;
}

async function requestJson(url) {
  const response = await fetch(url, {
    headers: { Accept: "application/json" },
    signal: AbortSignal.timeout(20_000),
    redirect: "error",
  });
  if (!response.ok)
    throw new Error(`${url.pathname} returned HTTP ${response.status}`);
  return response.json();
}

async function scanCatalogue(origin, readJson) {
  let total;
  let generatedAt;
  const items = [];
  for (
    let offset = 0;
    total === undefined || offset < total;
    offset += pageSize
  ) {
    const endpoint = new URL("/api/scholarships", origin);
    endpoint.search = new URLSearchParams({
      status: "all",
      view: "listings",
      sort: "title",
      offset,
      limit: pageSize,
    }).toString();
    const page = await readJson(endpoint);
    total ??= page.total;
    generatedAt ??= page.generated_at;
    if (
      !Number.isSafeInteger(total) ||
      total < 1 ||
      total > 1_000_000 ||
      page.total !== total ||
      page.offset !== offset ||
      page.limit !== pageSize ||
      !Array.isArray(page.items) ||
      page.items.length !== Math.min(pageSize, total - offset)
    ) {
      throw new Error(
        "Catalogue pagination changed or returned an incomplete result",
      );
    }
    if (
      page.items.some((record) =>
        ["test", "replay"].includes(record?.ingestion_mode),
      )
    ) {
      throw new Error("Test or replay records cannot be exported to Pages");
    }
    items.push(...page.items);
  }
  return publicCatalogue({ version: 1, generated_at: generatedAt, items });
}

export async function exportCatalogue(address, readJson = requestJson) {
  const origin = localApi(address);
  const health = await readJson(new URL("/api/health", origin));
  const meta = await readJson(new URL("/api/meta", origin));
  if (
    health.application !== "scholarship-map" ||
    health.implementation !== "Scala" ||
    health.status !== "ok" ||
    meta.mode !== "live"
  ) {
    throw new Error(
      "Pages export requires the healthy local live Scala catalogue",
    );
  }
  const snapshot = await scanCatalogue(origin, readJson);
  const confirmed = await scanCatalogue(origin, readJson);
  if (JSON.stringify(snapshot.items) !== JSON.stringify(confirmed.items)) {
    throw new Error(
      "Catalogue changed during export. Retry after the live pipeline has caught up.",
    );
  }
  return snapshot;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const [address = "http://127.0.0.1:8000", ...extra] = process.argv.slice(2);
  if (extra.length)
    throw new Error("Usage: npm run catalogue:export -- [local-api-origin]");
  const previous = await readPagesCatalogue();
  const candidate = await exportCatalogue(address);
  if (Date.parse(candidate.generated_at) <= Date.parse(previous.generated_at)) {
    throw new Error(
      "The exported catalogue must be newer than the existing snapshot",
    );
  }
  const bytes = serializeCatalogue(candidate, { includeChecksum: true });
  if (Buffer.byteLength(bytes) > maxAssetBytes)
    throw new Error("Public catalogue exceeds the Pages asset limit of 25 MiB");

  const temporary = new URL(
    `pages-catalogue-${randomUUID()}.tmp`,
    reviewedFile,
  );
  try {
    await writeFile(temporary, bytes, { encoding: "utf8", flag: "wx" });
    await rename(temporary, reviewedFile);
  } finally {
    await rm(temporary, { force: true });
  }
  console.log(
    `Exported ${candidate.items.length} public listings to data/pages-catalogue.json for review.`,
  );
}
