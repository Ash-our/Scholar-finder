import { useEffect, useState } from "react";
import type { CatalogueResponse, Filters, Profile, MapData } from "./types";

export const isSavedCatalogue = import.meta.env.MODE === "pages";

export async function fetchJson<T>(
  url: string,
  init?: RequestInit,
): Promise<T> {
  const headers = new Headers(init?.headers);
  headers.set("Accept", "application/json");
  // Pinggy documents this header for programmatic browser requests. It keeps
  // the tunnel's HTML screening page out of API and GeoJSON responses.
  headers.set("X-Pinggy-No-Screen", "1");
  let response: Response;
  try {
    response = await fetch(url, { ...init, headers });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError")
      throw error;
    throw new Error("تعذر الاتصال بالخدمة. تحقق من الاتصال وحاول مرة أخرى.");
  }
  let body: unknown;
  try {
    body = await response.json();
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError")
      throw error;
    throw new Error(
      "تعذّرت قراءة بيانات الخدمة. حدّث الصفحة أو جدّد الرابط التجريبي ثم أعد المحاولة.",
    );
  }
  if (!response.ok) {
    const detail =
      body && typeof body === "object" && "detail" in body ? body.detail : null;
    throw new Error(
      typeof detail === "string"
        ? detail
        : "تعذر إكمال الطلب. راجع المعلومات وحاول مجددًا.",
    );
  }
  return body as T;
}

export function request<T>(path: string, init?: RequestInit): Promise<T> {
  if (isSavedCatalogue)
    return import("./saved-catalogue").then(({ requestSaved }) =>
      requestSaved<T>(path),
    );
  return fetchJson<T>("/api" + path, init);
}

export function requestFiltered<T>(
  path: "/scholarships" | "/map" | "/insights",
  query: URLSearchParams,
  profile: Profile | null,
  signal: AbortSignal,
) {
  const url = path + "?" + query;
  if (!profile) return request<T>(url, { signal });
  return request<T>(url, {
    signal,
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(profile),
  });
}

type Selection = { filters: Filters; profile: Profile | null };

export function useCatalogue(
  filters: Filters,
  profile: Profile | null,
  page: number,
  refresh: number,
  enabled = true,
) {
  const [result, setResult] = useState<{ key: string; data: CatalogueResponse }>();
  const [overview, setOverview] = useState<{ key: string; map: MapData }>();
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const key = JSON.stringify({ filters, profile });
  const hasGeography = Boolean(filters.country || filters.placement || filters.bbox);
  const worldKey = JSON.stringify({
    filters: { ...filters, country: "", placement: "", bbox: "" },
    profile,
  });
  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const snapshot = JSON.parse(key) as Selection;
    const query = new URLSearchParams({
      ...snapshot.filters,
      offset: String(page * 30),
      limit: "30",
    });
    async function load() {
      setLoading(true);
      try {
        const next = await requestFiltered<CatalogueResponse>(
          "/scholarships",
          query,
          snapshot.profile,
          controller.signal,
        );
        if (!controller.signal.aborted) {
          setResult({ key, data: next });
          if (!hasGeography) setOverview({ key: worldKey, map: next.map });
          setError("");
        }
      } catch (reason) {
        if (!controller.signal.aborted)
          setError(
            reason instanceof Error ? reason.message : "تعذر تحميل المنح",
          );
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }
    const timer = window.setTimeout(load, 200);
    const interval = isSavedCatalogue
      ? undefined
      : window.setInterval(load, 10_000);
    return () => {
      controller.abort();
      clearTimeout(timer);
      clearInterval(interval);
    };
  }, [key, worldKey, hasGeography, page, refresh, enabled]);

  useEffect(() => {
    if (!enabled || !hasGeography) return;
    const controller = new AbortController();
    const snapshot = JSON.parse(worldKey) as Selection;
    const query = new URLSearchParams({ ...snapshot.filters });
    const load = () =>
      requestFiltered<MapData>("/map", query, snapshot.profile, controller.signal)
        .then((map) => {
          if (!controller.signal.aborted) setOverview({ key: worldKey, map });
        })
        .catch(() => {});
    void load();
    const timer = isSavedCatalogue
      ? undefined
      : window.setInterval(load, 10_000);
    return () => {
      controller.abort();
      clearInterval(timer);
    };
  }, [worldKey, hasGeography, refresh, enabled]);

  return {
    data: result?.data ?? null,
    map: result?.key === key ? result.data.map : undefined,
    countryOverview: overview?.key === worldKey ? overview.map : undefined,
    error,
    loading,
  };
}

export { readProfile, storeProfile } from "./student-profile";
