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

export function useCatalogue(
  filters: Filters,
  profile: Profile | null,
  page: number,
  refresh: number,
  enabled = true,
) {
  const [data, setData] = useState<CatalogueResponse | null>(null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const key = JSON.stringify({ filters, profile, page });
  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const snapshot = JSON.parse(key) as {
      filters: Filters;
      profile: Profile | null;
      page: number;
    };
    const query = new URLSearchParams({
      ...snapshot.filters,
      offset: String(snapshot.page * 30),
      limit: "30",
    });
    async function load() {
      setLoading(true);
      try {
        const next = await request<CatalogueResponse>(
          (snapshot.profile ? "/recommendations?" : "/scholarships?") + query,
          {
            signal: controller.signal,
            ...(snapshot.profile
              ? {
                  method: "POST",
                  headers: { "Content-Type": "application/json" },
                  body: JSON.stringify(snapshot.profile),
                }
              : {}),
          },
        );
        if (!controller.signal.aborted) {
          setData(next);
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
  }, [key, refresh, enabled]);
  return { data, error, loading };
}

export function readProfile(): Profile | null {
  try {
    const saved = JSON.parse(
      sessionStorage.getItem("scholarship-map-profile") || "null",
    );
    return saved?.version === 1 &&
      typeof saved.profile?.nationality === "string"
      ? saved.profile
      : null;
  } catch {
    return null;
  }
}

export function useCountryOverview(
  filters: Filters,
  profile: Profile | null,
  refresh = 0,
  enabled = true,
) {
  const [data, setData] = useState<MapData>();
  const key = JSON.stringify({
    filters: { ...filters, country: "", placement: "", bbox: "" },
    profile,
  });
  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const snapshot = JSON.parse(key) as {
      filters: Filters;
      profile: Profile | null;
    };
    const query = new URLSearchParams({ ...snapshot.filters });
    const load = () =>
      request<MapData>("/map?" + query, {
        signal: controller.signal,
        ...(snapshot.profile
          ? {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify(snapshot.profile),
            }
          : {}),
      })
        .then((value) => {
          if (!controller.signal.aborted) setData(value);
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
  }, [key, refresh, enabled]);
  return data;
}
export function storeProfile(profile: Profile | null) {
  try {
    if (profile)
      sessionStorage.setItem(
        "scholarship-map-profile",
        JSON.stringify({ version: 1, profile }),
      );
    else sessionStorage.removeItem("scholarship-map-profile");
  } catch {
    /* Session personalization still works if browser storage is disabled. */
  }
}
