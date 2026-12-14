import { degreeLabels, fieldLabels, titleOf } from "./labels";
import register from "../../data/countries.json";
import type {
  CatalogueResponse,
  CountrySummary,
  InsightsData,
  MapData,
  MapGroup,
  Metadata,
  Placement,
  Scholarship,
  SourceInfo,
  SourceResponse,
  Status,
} from "./types";

interface SavedCatalogue {
  version: 1;
  generated_at: string;
  items: Scholarship[];
  activity?: SourceResponse;
}

const statuses: Status[] = ["open", "upcoming", "unverified", "closed"];
const dateOnly = /^\d{4}-\d{2}-\d{2}$/;
const zoned = /(?:Z|[+-]\d{2}:?\d{2})$/i;
const clockFormats = new Map<string, Intl.DateTimeFormat>();

function localClock(now: number, timezone: string): string {
  let formatter = clockFormats.get(timezone);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat("sv-SE", {
      timeZone: timezone,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      fractionalSecondDigits: 3,
      hourCycle: "h23",
    });
    clockFormats.set(timezone, formatter);
  }
  return formatter.format(now).replace(" ", "T");
}

function compareToNow(value: string, now: number, timezone: string): number {
  if (!dateOnly.test(value) && zoned.test(value))
    return Date.parse(value) - now;
  const local = localClock(now, timezone);
  if (dateOnly.test(value)) return value.localeCompare(local.slice(0, 10));
  const normalized = value.replace(" ", "T");
  const timestamp = Date.parse(`${normalized}Z`);
  return Number.isFinite(timestamp) ? timestamp - Date.parse(`${local}Z`) : NaN;
}

export function savedApplicationState(
  record: Scholarship,
  now: number,
): Status {
  const timezone = record.deadline_timezone || "UTC";
  const {
    reported_status,
    deadline,
    opens_at,
    deadline_confidence,
    open_evidence,
  } = record;
  if (
    reported_status === "closed" ||
    (deadline &&
      deadline_confidence === "confirmed" &&
      compareToNow(deadline, now, timezone) < 0)
  )
    return "closed";
  if (opens_at && compareToNow(opens_at, now, timezone) > 0) return "upcoming";

  const verified = record.official_verified_at
    ? Date.parse(record.official_verified_at)
    : NaN;
  if (
    !Number.isFinite(verified) ||
    verified > now + 300_000 ||
    verified < now - 7 * 86_400_000 ||
    !record.official_url ||
    !record.identity_resolved
  )
    return "unverified";
  if (reported_status === "upcoming") return "upcoming";
  if (
    reported_status === "open" &&
    (open_evidence === "accepting_applications" || open_evidence === "rolling")
  )
    return "open";
  if (
    open_evidence === "date_window" &&
    opens_at &&
    deadline &&
    deadline_confidence === "confirmed"
  )
    return "open";
  return "unverified";
}

function locationFilter(query: URLSearchParams): (place: Placement) => boolean {
  const country = query.get("country")?.toUpperCase();
  const bbox = query.get("bbox");
  const [west, south, east, north] = bbox?.split(",").map(Number) ?? [];
  return (place) =>
    (!country || country === place.country) &&
    (!bbox ||
      (place.lat >= south &&
        place.lat <= north &&
        (west <= east
          ? place.lon >= west && place.lon <= east
          : place.lon >= west || place.lon <= east)));
}

function mapData(records: Scholarship[], query: URLSearchParams): MapData {
  const summaries = new Map<
    string,
    CountrySummary & { universities: Set<string> }
  >();
  const groups = new Map<string, MapGroup>();
  const country = query.get("country")?.toUpperCase();
  const matchesLocation = locationFilter(query);
  let placementCount = 0;
  let confirmed = 0;
  let unmapped = 0;

  for (const record of records) {
    const locations = record.placements.filter(matchesLocation);
    placementCount += locations.length;
    if (locations.length === 0) unmapped++;
    if (record.identity_resolved) confirmed++;

    for (const code of new Set(record.countries)) {
      if (country && code !== country) continue;
      let row = summaries.get(code);
      if (!row) {
        row = {
          country: code,
          listing_count: 0,
          confirmed_count: 0,
          university_count: 0,
          unlocated_count: 0,
          universities: new Set(),
        };
        summaries.set(code, row);
      }
      row.listing_count++;
      if (record.identity_resolved) row.confirmed_count++;
      const precise = locations.filter(
        (place) => place.country === code && place.precision !== "country",
      );
      if (precise.length === 0) row.unlocated_count++;
      for (const place of precise) row.universities.add(place.id);
    }

    for (const place of locations) {
      const key = `${place.country}:${place.id}`;
      let group = groups.get(key);
      if (!group) {
        group = {
          ...place,
          key,
          scholarship_ids: [],
          confirmed_scholarship_ids: [],
          confirmed_count: 0,
          unverified_count: 0,
        };
        groups.set(key, group);
      }
      if (group.scholarship_ids.includes(record.id)) continue;
      group.scholarship_ids.push(record.id);
      if (record.identity_resolved) {
        group.confirmed_scholarship_ids.push(record.id);
        group.confirmed_count++;
      } else group.unverified_count++;
    }
  }

  return {
    countries: Array.from(summaries.values(), ({ universities, ...row }) => ({
      ...row,
      university_count: universities.size,
    })),
    groups: [...groups.values()],
    opportunity_count: confirmed,
    unverified_listing_count: records.length - confirmed,
    placement_count: placementCount,
    unmapped_count: unmapped,
  };
}

function dateKey(value: string | null) {
  return value ? Date.parse(value) : 0;
}

function matchingListings(
  snapshot: SavedCatalogue,
  query: URLSearchParams,
  now: number,
): Scholarship[] {
  const search = query.get("q")?.toLowerCase();
  const country = query.get("country")?.toUpperCase();
  const degree = query.get("degree");
  const field = query.get("field");
  const funding = query.get("funding");
  const placement = query.get("placement");
  const status = query.get("status") || "discover";
  const inBounds = locationFilter(query);
  const records: Scholarship[] = [];

  for (const record of snapshot.items) {
    if (
      (search &&
        ![record.title, record.title_ar, record.provider].some((value) =>
          value?.toLowerCase().includes(search),
        )) ||
      (country && !record.countries.includes(country)) ||
      (degree && !record.degrees.some((value) => degree === value)) ||
      (field && !record.fields.includes(field)) ||
      (funding && record.funding !== funding) ||
      (placement &&
        !record.placements.some((place) => place.id === placement)) ||
      (query.get("bbox") && !record.placements.some(inBounds))
    )
      continue;
    const state = savedApplicationState(record, now);
    if (
      status === "discover"
        ? state === "closed"
        : status !== "all" && status !== state
    )
      continue;
    records.push({ ...record, application_state: state });
  }
  return records;
}

export function searchSavedCatalogue(
  snapshot: SavedCatalogue,
  query: URLSearchParams,
  now = Date.now(),
): CatalogueResponse {
  const records = matchingListings(snapshot, query, now);
  const statusCounts: Partial<Record<Status, number>> = {};
  let lastFetched: string | null = null;
  for (const record of records) {
    const state = record.application_state;
    statusCounts[state] = (statusCounts[state] ?? 0) + 1;
    if (!lastFetched || dateKey(lastFetched) < dateKey(record.fetched_at))
      lastFetched = record.fetched_at;
  }

  const sort = query.get("sort");
  records.sort((left, right) => {
    if (sort === "title") return titleOf(left).localeCompare(titleOf(right));
    if (sort === "added")
      return dateKey(right.added_at) - dateKey(left.added_at);
    if (sort === "newest")
      return dateKey(right.fetched_at) - dateKey(left.fetched_at);
    return (
      statuses.indexOf(left.application_state) -
        statuses.indexOf(right.application_state) ||
      (dateKey(left.deadline) || Infinity) -
        (dateKey(right.deadline) || Infinity) ||
      left.title.localeCompare(right.title)
    );
  });

  const offset = Number(query.get("offset") ?? 0);
  const limit = Number(query.get("limit") ?? 30);
  const map = mapData(records, query);
  return {
    items: records.slice(offset, offset + limit),
    total: records.length,
    offset,
    limit,
    map,
    confirmed_count: map.opportunity_count,
    unverified_listing_count: map.unverified_listing_count,
    status_counts: statusCounts,
    generated_at: snapshot.generated_at,
    last_fetched_at: lastFetched,
  };
}

function counts<T extends string>(
  records: Scholarship[],
  select: (record: Scholarship) => T[],
): [T, number][] {
  const values = new Map<T, number>();
  for (const record of records) {
    for (const value of new Set(select(record)))
      values.set(value, (values.get(value) ?? 0) + 1);
  }
  return [...values].sort(
    ([left, leftCount], [right, rightCount]) =>
      rightCount - leftCount || left.localeCompare(right),
  );
}

export function savedInsights(
  snapshot: SavedCatalogue,
  query: URLSearchParams,
  now = Date.now(),
): InsightsData {
  const records = matchingListings(snapshot, query, now);
  const deadlines = records.flatMap((record) => {
    const deadline = record.deadline;
    if (
      record.application_state !== "open" ||
      record.deadline_confidence !== "confirmed" ||
      !deadline ||
      !(compareToNow(deadline, now, record.deadline_timezone || "UTC") >= 0)
    )
      return [];
    return [{ id: record.id, title: titleOf(record), deadline }];
  });
  deadlines.sort(
    (left, right) =>
      dateKey(left.deadline) - dateKey(right.deadline) ||
      left.title.localeCompare(right.title),
  );

  return {
    computed_at: snapshot.generated_at,
    engine: "saved-catalogue",
    catalogue_size: snapshot.items.length,
    total_listings: records.length,
    confirmed_opportunities: records.filter(
      (record) => record.identity_resolved,
    ).length,
    by_country: counts(records, (record) => record.countries).map(
      ([country, opportunities]) => ({ country, opportunities }),
    ),
    by_degree: counts(records, (record) => record.degrees).map(
      ([degree, opportunities]) => ({ degree, opportunities }),
    ),
    by_funding: counts(records, (record) => [record.funding]).map(
      ([funding, opportunities]) => ({ funding, opportunities }),
    ),
    by_status: counts(records, (record) => [record.application_state]).map(
      ([status, listings]) => ({ status, listings }),
    ),
    upcoming_deadlines: deadlines.slice(0, 12),
  };
}

const sourceNames = new Map([
  ["finder", "مبادرة منح غزة"],
  ["iefa", "IEFA"],
  ["scholarpal", "ScholarPal"],
  ["official", "برامج الجامعات الرسمية"],
  ["scholars4dev", "Scholars4dev"],
  ["amideast", "Amideast"],
]);

type SavedSource = SourceInfo & {
  snapshot: { count: number; last_fetched_at: string };
};

export function savedSources(
  snapshot: SavedCatalogue,
): SourceResponse & { sources: SavedSource[] } {
  const sources = new Map<string, SavedSource>();
  for (const record of snapshot.items) {
    const id = record.source_id;
    const source = sources.get(id);
    if (!source) {
      sources.set(id, {
        id,
        name: sourceNames.get(id) ?? (record.provider || id),
        url: record.source_url,
        adapter: true,
        last_run: null,
        snapshot: { count: 1, last_fetched_at: record.fetched_at },
      });
    } else {
      source.snapshot.count++;
      if (
        dateKey(record.fetched_at) > dateKey(source.snapshot.last_fetched_at)
      ) {
        source.snapshot.last_fetched_at = record.fetched_at;
        source.url = record.source_url;
      }
    }
  }
  return {
    sources: [...sources.values()].sort(
      (left, right) =>
        right.snapshot.count - left.snapshot.count ||
        left.name.localeCompare(right.name),
    ),
    schedule: null,
    streaming: null,
  };
}

let savedCatalogue: Promise<SavedCatalogue> | undefined;

async function loadSnapshot(path: string) {
  const response = await fetch(path, {
    cache: "no-store",
    signal: AbortSignal.timeout(8000),
  });
  if (response.status !== 200) throw new Error();
  const snapshot: SavedCatalogue = await response.json();
  if (
    snapshot.version !== 1 ||
    !Number.isFinite(Date.parse(snapshot.generated_at)) ||
    !Array.isArray(snapshot.items) ||
    !snapshot.items.length
  ) throw new Error();
  return snapshot;
}

function getSavedCatalogue() {
  savedCatalogue ??= loadSnapshot("/api/catalogue")
    .catch(() => loadSnapshot("/data/catalogue.json"))
    .catch(() => {
      savedCatalogue = undefined;
      throw new Error("تعذر تحميل الفهرس المحفوظ. حاول مجددًا.");
    });
  return savedCatalogue;
}

export async function refreshSavedCatalogue() {
  if (!savedCatalogue) return false;
  const before = await savedCatalogue;
  const next = await loadSnapshot("/api/catalogue");
  if (Date.parse(next.generated_at) <= Date.parse(before.generated_at)) return false;
  savedCatalogue = Promise.resolve(next);
  return true;
}

export async function requestSaved<T>(path: string): Promise<T> {
  const [route, search] = path.split("?", 2);
  if (route === "/meta") {
    const metadata: Metadata = {
      countries: Object.entries(register.countries).map(([code, { name }]) => ({
        code,
        name,
      })),
      fields: Object.keys(fieldLabels),
      degrees: Object.keys(degreeLabels) as Metadata["degrees"],
    };
    return metadata as T;
  }

  const snapshot = await getSavedCatalogue();
  if (route.startsWith("/scholarships/")) {
    const id = decodeURIComponent(route.slice("/scholarships/".length));
    const record = snapshot.items.find((item) => item.id === id);
    if (!record) throw new Error("المنحة غير موجودة في الفهرس المحفوظ");
    return {
      ...record,
      application_state: savedApplicationState(record, Date.now()),
    } as T;
  }
  if (route === "/scholarships" || route === "/map") {
    const results = searchSavedCatalogue(snapshot, new URLSearchParams(search));
    return (route === "/map" ? results.map : results) as T;
  }
  if (route === "/insights") {
    return {
      ready: true,
      data: savedInsights(snapshot, new URLSearchParams(search)),
    } as T;
  }
  if (route === "/sources") {
    return (snapshot.activity
      ? { ...snapshot.activity, saved_at: snapshot.generated_at }
      : savedSources(snapshot)) as T;
  }
  throw new Error("هذه الخدمة متاحة في النسخة المحلية");
}
