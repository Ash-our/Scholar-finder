import {
  choice,
  number,
  safeLink,
  string,
  strings,
  timeZone,
  timestamp,
} from "./public-fields.mjs";

export { publicActivity } from "./public-activity.mjs";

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
