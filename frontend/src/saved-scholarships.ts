import { titleOf } from "./labels";
import { dateKey, savedApplicationState } from "./saved-application-state";
import { locationFilter, mapData } from "./saved-map";
import type {
  CatalogueResponse,
  Scholarship,
  SourceResponse,
  Status,
} from "./types";

export interface SavedCatalogue {
  version: 1;
  generated_at: string;
  items: Scholarship[];
  activity?: SourceResponse;
}

const statuses: Status[] = ["open", "upcoming", "unverified", "closed"];

export function matchingListings(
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
