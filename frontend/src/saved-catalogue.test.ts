import { describe, expect, it } from "vitest";
import { savedApplicationState, searchSavedCatalogue } from "./saved-catalogue";
import type { Scholarship } from "./types";

const listing: Scholarship = {
  id: "first",
  source_id: "official",
  source_record_id: "first",
  title: "Engineering fellowship",
  title_ar: null,
  provider: "Example university",
  source_url: "https://example.org/fellowship",
  official_url: "https://example.org/fellowship",
  cycle: null,
  countries: ["GB"],
  degrees: ["master"],
  fields: ["engineering"],
  funding: "full",
  description: "",
  eligibility_text: "",
  nationalities: [],
  excluded_nationalities: [],
  minimum_gpa: null,
  gpa_scale: null,
  extra_requirements: [],
  deadline: "2026-12-07",
  deadline_text: "",
  deadline_confidence: "confirmed",
  deadline_timezone: "Europe/Zurich",
  opens_at: null,
  open_evidence: "rolling",
  reported_status: "open",
  application_state: "unverified",
  official_verified_at: "2026-11-26T18:00:00Z",
  verification_note: "",
  fetched_at: "2026-11-26T17:00:00Z",
  source_checked_at: null,
  placements: [
    {
      id: "campus",
      name: "Example university",
      country: "GB",
      lat: 51,
      lon: 0,
      precision: "campus",
      source_url: "https://example.org",
    },
  ],
  identity_resolved: true,
  added_at: null,
  updated_at: null,
  first_streamed_at: null,
  last_event_id: null,
  last_observed_at: null,
  ingestion_mode: null,
};
const snapshot = {
  version: 1 as const,
  generated_at: "2026-11-26T17:59:57.130785Z",
  items: [
    listing,
    {
      ...listing,
      id: "second",
      title: "Engineering exchange",
      countries: ["FR"],
      placements: [{ ...listing.placements[0], country: "FR", lon: 2 }],
    },
    { ...listing, id: "third", title: "History scholarship", placements: [] },
  ],
};
const now = Date.parse(snapshot.generated_at);

describe("saved catalogue", () => {
  it("filters and paginates the listings without limiting the map to the current page", () => {
    const all = searchSavedCatalogue(
      snapshot,
      new URLSearchParams("status=all&limit=1"),
      now,
    );
    expect(all.total).toBe(3);
    expect(all.items).toHaveLength(1);
    expect(all.map.groups).toHaveLength(2);

    const first = all.items[0];
    const query = new URLSearchParams({
      status: "all",
      q: first.title,
      country: first.countries[0],
    });
    const filtered = searchSavedCatalogue(snapshot, query, now);
    expect(filtered.items.some((item) => item.id === first.id)).toBe(true);
    expect(filtered.map.countries.map(({ country }) => country)).toEqual([
      first.countries[0],
    ]);
    expect(
      filtered.map.groups.every(
        ({ country }) => country === first.countries[0],
      ),
    ).toBe(true);

    const second = searchSavedCatalogue(
      snapshot,
      new URLSearchParams("status=all&limit=1&offset=1"),
      now,
    );
    expect(second.items[0].id).not.toBe(first.id);
    expect(second.map.placement_count).toBe(all.map.placement_count);
  });

  it("ages out date verification and closes confirmed deadlines in the source timezone", () => {
    expect(savedApplicationState(listing, now)).toBe("open");
    expect(
      savedApplicationState(listing, Date.parse("2026-12-07T22:59:59Z")),
    ).toBe("unverified");
    expect(
      savedApplicationState(listing, Date.parse("2026-12-07T23:00:01Z")),
    ).toBe("closed");
  });
});
