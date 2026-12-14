import { afterEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, renderHook } from "@testing-library/react";
import { fetchJson, request, requestFiltered, useCatalogue } from "./api";
import type { Filters, Profile } from "./types";

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("JSON transport through the public preview", () => {
  it("requests JSON directly instead of the tunnel screening HTML", async () => {
    const fetch = vi.fn().mockResolvedValue(new Response('{"total":347}'));
    vi.stubGlobal("fetch", fetch);
    await expect(request("/scholarships")).resolves.toEqual({ total: 347 });
    const [url, init] = fetch.mock.calls[0];
    expect(url).toBe("/api/scholarships");
    const headers = new Headers(init?.headers);
    expect(headers.get("Accept")).toBe("application/json");
    expect(headers.get("X-Pinggy-No-Screen")).toBe("1");
  });

  it("preserves POST content headers, payload, credentials and cancellation", async () => {
    const fetch = vi.fn().mockResolvedValue(new Response('{"items":[]}'));
    vi.stubGlobal("fetch", fetch);
    const headers = new Headers({ "Content-Type": "application/json" });
    const signal = new AbortController().signal;
    await request("/scholarships", {
      method: "POST",
      headers,
      body: '{"degree":"master"}',
      credentials: "same-origin",
      signal,
    });
    const init = fetch.mock.calls[0][1];
    expect(new Headers(init.headers).get("Content-Type")).toBe(
      "application/json",
    );
    expect(new Headers(init.headers).get("X-Pinggy-No-Screen")).toBe("1");
    expect(init).toMatchObject({
      method: "POST",
      body: '{"degree":"master"}',
      credentials: "same-origin",
      signal,
    });
    expect(headers.has("X-Pinggy-No-Screen")).toBe(false);
  });

  it("explains an HTML response in Arabic instead of exposing JSON.parse", async () => {
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValue(
          new Response("<!DOCTYPE html><title>Pinggy</title>", { status: 200 }),
        ),
    );
    await expect(request("/scholarships")).rejects.toThrow(
      "تعذّرت قراءة بيانات الخدمة",
    );
  });

  it("retains real server error details and aborts", async () => {
    const abort = new DOMException("Cancelled", "AbortError");
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValueOnce(
          new Response('{"detail":"الخدمة غير متاحة مؤقتًا"}', { status: 503 }),
        )
        .mockRejectedValueOnce(abort),
    );
    await expect(request("/scholarships")).rejects.toThrow(
      "الخدمة غير متاحة مؤقتًا",
    );
    await expect(request("/scholarships")).rejects.toBe(abort);
  });

  it("protects the country GeoJSON request without adding an API prefix", async () => {
    const data = { type: "FeatureCollection", features: [] };
    const fetch = vi.fn().mockResolvedValue(new Response(JSON.stringify(data)));
    vi.stubGlobal("fetch", fetch);
    await expect(fetchJson("/data/countries.geojson")).resolves.toEqual(data);
    expect(fetch.mock.calls[0][0]).toBe("/data/countries.geojson");
    expect(
      new Headers(fetch.mock.calls[0][1].headers).get("X-Pinggy-No-Screen"),
    ).toBe("1");
  });
});

describe("catalogue, map and insights requests", () => {
  const filters: Filters = {
    q: "science", country: "", placement: "", bbox: "", status: "open",
    degree: "", field: "", funding: "", sort: "deadline",
  };
  const profile: Profile = {
    nationality: "PS", degree: "master", field: "engineering",
    gpa: 3.7, gpa_scale: 4, preferred_countries: [],
  };
  const map = (count: number) => ({ opportunity_count: count });
  const tick = (ms = 200) => act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });

  it("keeps optional profile data in the POST body on the same insights URL", async () => {
    const fetch = vi.fn(async () => Response.json({ ready: false }));
    vi.stubGlobal("fetch", fetch);
    const query = new URLSearchParams({ country: "DE" });
    const signal = new AbortController().signal;
    await requestFiltered("/insights", query, null, signal);
    await requestFiltered("/insights", query, profile, signal);
    expect(fetch.mock.calls).toEqual([
      ["/api/insights?country=DE", { headers: expect.any(Headers), signal }],
      ["/api/insights?country=DE", expect.objectContaining({
        method: "POST", body: JSON.stringify(profile), signal,
      })],
    ]);
  });

  it("uses the full map included in each page and poll without a second request", async () => {
    vi.useFakeTimers();
    const fetch = vi.fn(async (_url: string, _init: RequestInit) =>
      Response.json({ map: map(95) }),
    );
    vi.stubGlobal("fetch", fetch);
    const { result, rerender } = renderHook((page) => useCatalogue(filters, null, page, 0), {
      initialProps: 0,
    });
    await tick(10_000);
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(result.current.countryOverview).toBe(result.current.data?.map);
    rerender(1);
    await tick();
    expect(fetch).toHaveBeenCalledTimes(3);
    for (const [url, init] of fetch.mock.calls) {
      expect(url).toMatch(/^\/api\/scholarships\?/);
      expect(init.method ?? "GET").toBe("GET");
      expect(init.body).toBeUndefined();
    }
    expect(fetch.mock.calls[2][0]).toContain("offset=30");
  });

  it.each([{ country: "DE" }, { placement: "berlin" }, { bbox: "10,50,15,54" }])(
    "fetches worldwide matches only while a geographic filter is active (%o)",
    async (geography) => {
      vi.useFakeTimers();
      const fetch = vi.fn()
        .mockResolvedValueOnce(Response.json(map(27)))
        .mockResolvedValueOnce(Response.json({ map: map(3) }))
        .mockResolvedValueOnce(Response.json({ map: map(29) }));
      vi.stubGlobal("fetch", fetch);
      const { result, rerender } = renderHook(
        (selection: Filters) => useCatalogue(selection, profile, 0, 0),
        { initialProps: { ...filters, ...geography } },
      );
      await tick();
      const [url, init] = fetch.mock.calls[0];
      expect(url).toMatch(/^\/api\/map\?/);
      const query = new URL(url, "http://localhost").searchParams;
      expect(Object.fromEntries(query)).toEqual(filters);
      expect(init).toMatchObject({ method: "POST", body: JSON.stringify(profile) });
      expect(fetch.mock.calls[1][0]).toMatch(/^\/api\/scholarships\?/);
      expect(fetch.mock.calls[1][1]).toMatchObject({ method: "POST", body: JSON.stringify(profile) });
      expect(result.current.map).toEqual(map(3));
      expect(result.current.countryOverview).toEqual(map(27));

      rerender(filters);
      expect(init.signal.aborted).toBe(true);
      expect(result.current.countryOverview).toEqual(map(27));
      await tick();
      expect(fetch).toHaveBeenCalledTimes(3);
      expect(result.current.countryOverview).toEqual(map(29));
      expect(result.current.countryOverview).toBe(result.current.data?.map);
    },
  );

  it("drops both old maps when the profile is cleared and reloads without it", async () => {
    vi.useFakeTimers();
    const fetch = vi.fn()
      .mockResolvedValueOnce(Response.json(map(27)))
      .mockResolvedValueOnce(Response.json({ map: map(3) }))
      .mockResolvedValueOnce(Response.json(map(95)))
      .mockResolvedValueOnce(Response.json({ map: map(11) }));
    vi.stubGlobal("fetch", fetch);
    const { result, rerender } = renderHook(
      (student: Profile | null) => useCatalogue({ ...filters, country: "DE" }, student, 0, 0),
      { initialProps: profile as Profile | null },
    );
    await tick();
    rerender(null);
    expect(result.current.map).toBeUndefined();
    expect(result.current.countryOverview).toBeUndefined();
    await tick();
    expect(result.current.countryOverview).toEqual(map(95));
    expect(result.current.map).toEqual(map(11));
    for (const [, init] of fetch.mock.calls.slice(2)) {
      expect(init.method ?? "GET").toBe("GET");
      expect(init.body).toBeUndefined();
    }
  });
});
