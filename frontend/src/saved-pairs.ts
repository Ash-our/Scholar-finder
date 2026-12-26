import approvals from "../../scala/src/main/resources/approved-duplicates.json";
import { savedApplicationState } from "./saved-application-state";
import type { Scholarship } from "./types";

type Evidence = (typeof approvals)[number]["left" | "right"];

// Match the review fields only. Fresh verification timestamps can change without
// changing the award. The recorded degrees are sorted by DuplicateReviews.
function unchanged(record: Scholarship, evidence: Evidence) {
  return (Object.keys(evidence) as (keyof Evidence)[]).every((key) => {
    if (key === "degrees") {
      const degrees = [...record.degrees].sort();
      return (
        degrees.length === evidence.degrees.length &&
        degrees.every((degree, i) => degree === evidence.degrees[i])
      );
    }
    return (record[key] ?? null) === evidence[key];
  });
}

export function reviewedPartners(items: Scholarship[]) {
  const index = new Map(items.map((item) => [item.id, item]));
  const partners = new Map<string, Scholarship>();
  for (const { left, right } of approvals) {
    const a = index.get(left.id);
    const b = index.get(right.id);
    if (!a || !b || !unchanged(a, left) || !unchanged(b, right)) continue;
    partners.set(a.id, b);
    partners.set(b.id, a);
  }
  return partners;
}

export function withSources(
  record: Scholarship,
  partners: Map<string, Scholarship>,
  now: number,
): Scholarship {
  const other = partners.get(record.id);
  if (!other) return record;
  return {
    ...record,
    related_listings: [
      { ...other, application_state: savedApplicationState(other, now) },
    ],
  };
}

// A map pin must use the visible result ID, even when the other source supplied it.
export function mapRecord(
  record: Scholarship,
  other?: Scholarship,
): Scholarship {
  if (!other) return record;
  const places = new Map(
    [...other.placements, ...record.placements].map((p) => [
      p.country + ":" + p.id,
      p,
    ]),
  );
  return {
    ...record,
    countries: [...new Set([...record.countries, ...other.countries])],
    placements: [...places.values()],
  };
}
