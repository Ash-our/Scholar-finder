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

const validTimeZones = new Set();

function timeZone(value) {
  const zone = string(value, "deadline_timezone", {
    optional: true,
    nonempty: true,
  });
  if (zone === null || validTimeZones.has(zone)) return zone;
  try {
    if (/^[+-]/.test(zone)) throw new Error("Offset is not an IANA name");
    new Intl.DateTimeFormat("en", { timeZone: zone });
    validTimeZones.add(zone);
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

function count(value) {
  if (!Number.isSafeInteger(value) || value < 0) throw new Error("Invalid count");
  return value;
}

export function publicActivity({ sources, streaming, schedule }) {
  if (!Array.isArray(sources) || !sources.length || sources.length > 200)
    throw new Error("Invalid sources");
  return {
    sources: sources.map(({ id, name, adapter, note, url, last_run: run }) => ({
      id: string(id, "source.id", { nonempty: true }),
      name: string(name, "source.name", { nonempty: true }),
      url: safeLink(url, "source.url"),
      adapter: adapter === true,
      note: string(note, "source.note", { optional: true }),
      last_run: run && {
        status: choice(run.status, "status", ["ok", "partial", "error", "running"]),
        last_success_at: timestamp(run.last_success_at, "last_success_at", true),
        last_started_at: timestamp(run.last_started_at, "last_started_at", true),
        records: run.records == null ? undefined : count(run.records),
      },
    })),
    schedule: schedule && {
      status: choice(schedule.status, "schedule", ["running", "finished", "waiting"]),
      interval_seconds: count(schedule.interval_seconds),
      run_started_at: timestamp(schedule.run_started_at, "run_started_at"),
      last_finished_at: timestamp(schedule.last_finished_at, "last_finished_at", true),
      next_run_at: null,
      scheduler_connected: false,
    },
    streaming: streaming && {
      processed_events: count(streaming.processed_events),
      invalid_events: count(streaming.invalid_events),
      windows: streaming.windows.slice(0, 12).map((row) => ({
        source_id: string(row.source_id, "source_id"),
        event_type: choice(row.event_type, "event_type", ["discovered", "updated", "closed"]),
        window_start: timestamp(row.window_start, "window_start"),
        window_end: timestamp(row.window_end, "window_end"),
        updated_at: timestamp(row.updated_at, "updated_at"),
        count: count(row.count),
      })),
    },
  };
}
