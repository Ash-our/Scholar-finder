import { afterEach, describe, expect, it, vi } from "vitest";
import { fetchJson, request } from "./api";

afterEach(() => vi.unstubAllGlobals());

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
    await request("/recommendations", {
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
