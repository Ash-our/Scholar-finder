import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";

export const repository = new URL("../../", import.meta.url);
export const reviewedFile = new URL("data/pages-catalogue.json", repository);
export const maxAssetBytes = 25 * 1024 * 1024;

function string(value, name, { optional = false, nonempty = false } = {}) {
  if (value == null && optional) return null;
  if (typeof value !== "string" || (nonempty && !value.trim())) {
    throw new Error(
      `${name} must be ${nonempty ? "a non-empty string" : "a string"}`,
    );
  }
  return value;
}

function timestamp(value, name, optional = false) {
  const date = string(value, name, { optional, nonempty: true });
  if (date === null) return null;
  const basicDate = /^(\d{4})(\d{2})(\d{2})$/.exec(date);
  // Scala treats these two legacy spellings as a local midnight, with no
  // whole-day deadline semantics. Normalize them for the browser clock.
  let portable = basicDate
    ? `${basicDate[1]}-${basicDate[2]}-${basicDate[3]}T00:00:00`
    : date.replace(/^(\d{4}-\d{2}-\d{2})Z$/, "$1T00:00:00").replace(" ", "T");
  portable = portable.replace(/(T.+[+-]\d{2})$/, "$1:00");
  if (!Number.isFinite(Date.parse(portable))) {
    throw new Error(`${name} must be a valid date`);
  }
  return portable;
}

function safeLink(value, name, optional = false) {
  const link = string(value, name, { optional, nonempty: true });
  if (link === null) return null;
  let parsed;
  try {
    parsed = new URL(link);
  } catch {
    throw new Error(`${name} must be an absolute URL`);
  }
  if (
    !["http:", "https:"].includes(parsed.protocol) ||
    parsed.username ||
    parsed.password
  ) {
    throw new Error(`${name} must be an HTTP(S) URL without credentials`);
  }
  return link;
}

function timeZone(value) {
  const zone = string(value, "deadline_timezone", {
    optional: true,
    nonempty: true,
  });
  if (zone === null) return null;
  try {
    if (/^[+-]/.test(zone)) throw new Error("Offset is not an IANA name");
    new Intl.DateTimeFormat("en", { timeZone: zone });
  } catch {
    throw new Error(
      "deadline_timezone must be an IANA time zone supported in the browser",
    );
  }
  return zone;
}

function number(value, name, minimum, maximum, optional = false) {
  if (value == null && optional) return null;
  if (!Number.isFinite(value) || value < minimum || value > maximum) {
    throw new Error(`${name} is outside its permitted range`);
  }
  return value;
}

function strings(value, name) {
  if (!Array.isArray(value)) throw new Error(`${name} must be an array`);
  return value.map((item) => string(item, name, { nonempty: true }));
}

function choice(value, name, allowed, optional = false) {
  if (value == null && optional) return null;
  if (!allowed.includes(value)) throw new Error(`Invalid ${name}`);
  return value;
}

function placement(value) {
  if (!value || typeof value !== "object") throw new Error("Invalid placement");
  return {
    id: string(value.id, "placement.id", { nonempty: true }),
    name: string(value.name, "placement.name", { nonempty: true }),
    country: string(value.country, "placement.country", { nonempty: true }),
    lat: number(value.lat, "placement.lat", -90, 90),
    lon: number(value.lon, "placement.lon", -180, 180),
    precision: choice(value.precision, "placement precision", [
      "campus",
      "city",
      "country",
    ]),
    source_url: safeLink(value.source_url, "placement.source_url"),
  };
}

function publicListing(record) {
  if (
    !record ||
    typeof record !== "object" ||
    !Array.isArray(record.placements)
  ) {
    throw new Error("Invalid scholarship listing");
  }
  if (typeof record.identity_resolved !== "boolean") {
    throw new Error("Invalid scholarship identity flag");
  }
  const required = { nonempty: true };
  const optional = { optional: true };
  return {
    id: string(record.id, "id", required),
    source_id: string(record.source_id, "source_id", required),
    source_record_id: string(
      record.source_record_id,
      "source_record_id",
      required,
    ),
    title: string(record.title, "title", required),
    title_ar: string(record.title_ar, "title_ar", optional),
    provider: string(record.provider, "provider"),
    source_url: safeLink(record.source_url, "source_url"),
    official_url: safeLink(record.official_url, "official_url", true),
    cycle: string(record.cycle, "cycle", optional),
    countries: strings(record.countries, "countries"),
    degrees: strings(record.degrees, "degrees").map((value) =>
      choice(value, "degree", [
        "bachelor",
        "master",
        "phd",
        "postdoc",
        "research",
        "other",
      ]),
    ),
    fields: strings(record.fields, "fields"),
    funding: choice(record.funding, "funding", [
      "full",
      "partial",
      "tuition",
      "stipend",
      "unknown",
    ]),
    description: "",
    eligibility_text: "",
    nationalities: strings(record.nationalities, "nationalities"),
    excluded_nationalities: strings(
      record.excluded_nationalities,
      "excluded_nationalities",
    ),
    minimum_gpa: number(record.minimum_gpa, "minimum_gpa", 0, Infinity, true),
    gpa_scale: number(record.gpa_scale, "gpa_scale", 0, Infinity, true),
    extra_requirements: [],
    deadline: timestamp(record.deadline, "deadline", true),
    deadline_text: string(record.deadline_text, "deadline_text"),
    deadline_timezone: timeZone(record.deadline_timezone),
    deadline_confidence: choice(
      record.deadline_confidence,
      "deadline confidence",
      ["confirmed", "estimated", "recurring", "unknown"],
    ),
    opens_at: timestamp(record.opens_at, "opens_at", true),
    open_evidence: choice(
      record.open_evidence,
      "open evidence",
      ["accepting_applications", "date_window", "rolling"],
      true,
    ),
    reported_status: choice(record.reported_status, "reported status", [
      "open",
      "upcoming",
      "closed",
      "unknown",
    ]),
    application_state: "unverified", // Pages derives the current state from dated evidence.
    official_verified_at: timestamp(
      record.official_verified_at,
      "official_verified_at",
      true,
    ),
    verification_note: string(record.verification_note, "verification_note"),
    fetched_at: timestamp(record.fetched_at, "fetched_at"),
    source_checked_at: timestamp(
      record.source_checked_at,
      "source_checked_at",
      true,
    ),
    placements: record.placements.map(placement),
    identity_resolved: record.identity_resolved,
    added_at: timestamp(record.added_at, "added_at", true),
    updated_at: timestamp(record.updated_at, "updated_at", true),
    first_streamed_at: null,
    last_event_id: null,
    last_observed_at: null,
    ingestion_mode: null,
  };
}

export function publicCatalogue(value) {
  if (
    value?.version !== 1 ||
    !Array.isArray(value.items) ||
    !value.items.length
  ) {
    throw new Error("Expected a non-empty version 1 catalogue");
  }
  const ids = new Set();
  const items = value.items.map((record) => {
    const listing = publicListing(record);
    if (ids.has(listing.id)) throw new Error(`Duplicate listing ${listing.id}`);
    ids.add(listing.id);
    return listing;
  });
  items.sort((left, right) =>
    left.id < right.id ? -1 : Number(left.id > right.id),
  );
  return {
    version: 1,
    generated_at: timestamp(value.generated_at, "generated_at"),
    items,
  };
}

export function readReviewedCatalogue(source) {
  const reviewed = JSON.parse(source);
  const catalogue = publicCatalogue(reviewed);
  if (reviewed.sha256 !== checksum(catalogue)) {
    throw new Error("Reviewed catalogue does not match its recorded SHA-256");
  }
  return catalogue;
}

export async function readPagesCatalogue() {
  try {
    return readReviewedCatalogue(await readFile(reviewedFile, "utf8"));
  } catch (error) {
    if (error.code !== "ENOENT") throw error;
  }
  const manifest = JSON.parse(
    await readFile(new URL("data/catalogue-manifest.json", repository), "utf8"),
  );
  const seed = await readFile(new URL("data/sample.jsonl", repository));
  if (createHash("sha256").update(seed).digest("hex") !== manifest.sha256) {
    throw new Error("Initial catalogue does not match its recorded SHA-256");
  }
  const items = seed
    .toString("utf8")
    .trim()
    .split(/\r?\n/)
    .map((line) => JSON.parse(line));
  if (items.length !== manifest.records)
    throw new Error("Initial catalogue count does not match its manifest");
  return publicCatalogue({
    version: 1,
    generated_at: manifest.snapshot_at,
    items,
  });
}

function checksum({ version, generated_at, items }) {
  return createHash("sha256")
    .update(JSON.stringify({ version, generated_at, items }))
    .digest("hex");
}

export function serializeCatalogue(
  catalogue,
  { includeChecksum = false } = {},
) {
  const { version, generated_at, items } = catalogue;
  const manifest = includeChecksum
    ? `  "sha256": "${checksum(catalogue)}",\n`
    : "";
  return `{
  "version": ${version},
  "generated_at": ${JSON.stringify(generated_at)},
${manifest}  "items": [
${items.map((item) => `    ${JSON.stringify(item)}`).join(",\n")}
  ]
}\n`;
}
