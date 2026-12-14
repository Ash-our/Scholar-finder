import { titleOf } from "./labels";
import { compareToNow, dateKey } from "./saved-application-state";
import { matchingListings, type SavedCatalogue } from "./saved-scholarships";
import type { InsightsData, Scholarship } from "./types";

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
