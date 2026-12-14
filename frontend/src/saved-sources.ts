import { dateKey } from "./saved-application-state";
import type { SavedCatalogue } from "./saved-scholarships";
import type { SourceInfo, SourceResponse } from "./types";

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
