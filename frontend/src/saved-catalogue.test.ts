// @vitest-environment node
import { serializeCatalogue } from "../scripts/pages-catalogue.mjs";
import { publicCatalogue } from "../scripts/public-catalogue.mjs";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  savedApplicationState,
  savedInsights,
  savedSources,
  searchSavedCatalogue,
} from "./saved-catalogue";
import type { Scholarship } from "./types";
import approvals from "../../scala/src/main/resources/approved-duplicates.json";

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

describe("Pages snapshot selection", () => {
  const api = "/api/catalogue";
  const packaged = "/data/catalogue.json";
  const git =
    "https://raw.githubusercontent.com/Ash-our/Scholar-finder/main/data/pages-catalogue.json";
  const newer = {
    ...snapshot,
    generated_at: "2026-12-14T12:00:00Z",
    items: [...snapshot.items, { ...listing, id: "new" }],
  };
  const activity = {
    streaming: null,
    sources: [
      {
        id: "official",
        name: "Official",
        adapter: true,
        note: null,
        url: listing.source_url,
        last_run: null,
      },
    ],
    schedule: null,
  };

  async function load(files: Record<string, unknown>) {
    vi.resetModules();
    vi.stubGlobal(
      "fetch",
      vi.fn(async (path: string) =>
        path in files
          ? Response.json(files[path])
          : new Response(null, { status: 503 }),
      ),
    );
    return import("./saved-catalogue");
  }

  afterEach(() => vi.unstubAllGlobals());

  it("keeps the requested source on detail lookup and projects each listing's own status", async () => {
    const { left, right } = approvals[0];
    const { requestSaved } = await load({
      [packaged]: {
        ...snapshot,
        items: [
          { ...listing, ...left, reported_status: "closed" },
          { ...listing, ...right, verification_note: "Second source" },
        ],
      },
    });
    const detail = await requestSaved<Scholarship>("/scholarships/" + right.id);
    expect(detail).toMatchObject({
      id: right.id,
      verification_note: "Second source",
      related_listings: [
        { id: left.id, deadline: left.deadline, application_state: "closed" },
      ],
    });
  });

  const reviewed = JSON.parse(
    serializeCatalogue(publicCatalogue(newer), { includeChecksum: true }),
  );

  it("reads the latest reviewed Git catalogue once for concurrent views without sending filters", async () => {
    const { requestSaved } = await load({
      [api]: snapshot,
      [packaged]: snapshot,
      [git]: reviewed,
    });
    const [list, insights] = await Promise.all([
      requestSaved("/scholarships?status=all&q=Engineering"),
      requestSaved("/insights?status=all"),
    ]);
    expect(list).toMatchObject({ generated_at: newer.generated_at });
    expect(insights).toMatchObject({ data: { catalogue_size: 4 } });
    expect(fetch).toHaveBeenCalledTimes(3);
    expect(fetch).toHaveBeenCalledWith(
      git,
      expect.objectContaining({
        credentials: "omit",
        referrerPolicy: "no-referrer",
        redirect: "error",
      }),
    );
  });

  it("rejects unchecked or changed Git data, then picks up a valid refresh", async () => {
    const files: Record<string, unknown> = {
      [packaged]: snapshot,
      [git]: newer,
    };
    const { requestSaved, refreshSavedCatalogue } = await load(files);
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 3,
    });
    files[git] = { ...reviewed, items: snapshot.items };
    expect(await refreshSavedCatalogue()).toBe(false);
    files[git] = reviewed;
    expect(await refreshSavedCatalogue()).toBe(true);
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 4,
    });
    files[api] = {
      ...snapshot,
      generated_at: "2026-12-18T00:00:00Z",
      activity,
    };
    expect(await refreshSavedCatalogue()).toBe(true);
    expect(await requestSaved("/sources")).toMatchObject(activity);
  });

  it("uses the newer packaged catalogue even when the API succeeds", async () => {
    const { requestSaved } = await load({
      [api]: { ...snapshot, activity },
      [packaged]: newer,
    });
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 4,
    });
    expect(await requestSaved("/scholarships/new")).toMatchObject({
      id: "new",
    });
    expect(await requestSaved("/sources")).toMatchObject({
      sources: [{ snapshot: { count: 4 } }],
    });
  });

  it("picks up a new deployment on refresh and keeps it through outages and rollbacks", async () => {
    const files: Record<string, unknown> = { [api]: snapshot };
    const { requestSaved, refreshSavedCatalogue } = await load(files);
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 3,
    });
    files[packaged] = newer;
    expect(await refreshSavedCatalogue()).toBe(true);
    delete files[packaged];
    expect(await refreshSavedCatalogue()).toBe(false);
    delete files[api];
    expect(await refreshSavedCatalogue()).toBe(false);
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 4,
    });
  });

  it("refreshes listings and activity together when the API catches up", async () => {
    const files: Record<string, unknown> = { [packaged]: snapshot };
    const { requestSaved, refreshSavedCatalogue } = await load(files);
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 3,
    });
    files[api] = { ...newer, activity };
    expect(await refreshSavedCatalogue()).toBe(true);
    expect(await refreshSavedCatalogue()).toBe(false);
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 4,
    });
    expect(await requestSaved("/sources")).toEqual({
      ...activity,
      saved_at: newer.generated_at,
    });
  });

  it("retries after a failed load and ignores invalid snapshots with newer dates", async () => {
    const files: Record<string, unknown> = {};
    const { requestSaved } = await load(files);
    await expect(requestSaved("/scholarships")).rejects.toThrow("تعذر تحميل");
    files[api] = { ...newer, items: [listing, listing] };
    files[packaged] = snapshot;
    expect(await requestSaved("/scholarships?status=all")).toMatchObject({
      total: 3,
    });
  });
});

describe("saved catalogue", () => {
  it("groups only unchanged approvals before sorting, counts, map and pages", () => {
    const items = approvals.flatMap(({ left, right }) =>
      [left, right].map(
        (source) =>
          ({
            ...listing,
            ...source,
            verification_note: source.id,
          }) as Scholarship,
      ),
    );
    const saved = { ...snapshot, items };
    const search = (params: string) =>
      searchSavedCatalogue(saved, new URLSearchParams(params), now);
    expect(items).toHaveLength(30);
    expect(new Set(items.map((item) => item.id)).size).toBe(items.length);
    const results = search("status=all&limit=1");
    expect(results.total).toBe(15);
    expect(results.items).toHaveLength(1);
    expect(results.map.groups[0].scholarship_ids).toHaveLength(15);
    expect(results.map.placement_count).toBe(15);
    expect(search("status=all&offset=15").items).toEqual([]);
    expect(
      savedInsights(saved, new URLSearchParams("status=all"), now)
        .total_listings,
    ).toBe(30);
    expect(search("q=Galway").items).toMatchObject([
      {
        id: "finder-6240",
        deadline: "2027-01-08",
        related_listings: [
          { deadline: "2027-02-02", verification_note: "scholars4dev-32418" },
        ],
      },
    ]);
    expect(
      search("q=Galway+PhD+Scholarships+for+International").items[0].id,
    ).toBe("scholars4dev-32418");
    expect(items.every((row) => !("related_listings" in row))).toBe(true);
    items[0].official_verified_at = null;
    expect(search("q=Galway&status=open").items[0].id).toBe(items[1].id);
    expect(search("q=Galway&status=unverified").total).toBe(0);
    items[1].deadline_text = "New round";
    expect(search("status=all").total).toBe(16);
    expect(
      search("q=Galway").items.every((row) => !("related_listings" in row)),
    ).toBe(true);
  });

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

  it("summarizes all matching records without applying the list page limit", () => {
    const insights = savedInsights(
      snapshot,
      new URLSearchParams("q=Engineering&limit=1&offset=1"),
      now,
    );
    expect(insights).toMatchObject({
      engine: "saved-catalogue",
      computed_at: snapshot.generated_at,
      catalogue_size: 3,
      total_listings: 2,
      confirmed_opportunities: 2,
      by_country: [
        { country: "FR", opportunities: 1 },
        { country: "GB", opportunities: 1 },
      ],
      by_degree: [{ degree: "master", opportunities: 2 }],
      by_funding: [{ funding: "full", opportunities: 2 }],
      by_status: [{ status: "open", listings: 2 }],
    });
    expect(insights.upcoming_deadlines).toHaveLength(2);
    const late = savedInsights(
      snapshot,
      new URLSearchParams("status=all"),
      Date.parse("2026-12-05T00:00:00Z"),
    );
    expect(late.upcoming_deadlines).toEqual([]);
  });

  it("reports source snapshot counts and observed dates without inventing live activity", () => {
    const latest = "2026-11-26T17:30:00Z";
    const latestSource = "https://example.org/newer-listing";
    const sources = savedSources({
      ...snapshot,
      items: [
        listing,
        {
          ...listing,
          id: "latest",
          fetched_at: latest,
          source_url: latestSource,
        },
        { ...listing, id: "third", source_id: "new-programme" },
      ],
    });
    expect(sources.streaming).toBeNull();
    expect(sources.schedule).toBeNull();
    expect(sources.sources).toMatchObject([
      {
        id: "official",
        url: latestSource,
        last_run: null,
        snapshot: { count: 2, last_fetched_at: latest },
      },
      {
        id: "new-programme",
        name: listing.provider,
        last_run: null,
        snapshot: { count: 1, last_fetched_at: listing.fetched_at },
      },
    ]);
  });
});
