import type {
  CountrySummary,
  MapData,
  MapGroup,
  Placement,
  Scholarship,
} from "./types";

export function locationFilter(query: URLSearchParams): (place: Placement) => boolean {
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

export function mapData(records: Scholarship[], query: URLSearchParams): MapData {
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
