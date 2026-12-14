import { degreeLabels, fieldLabels } from "./labels";
import register from "../../data/countries.json";
import type { Metadata } from "./types";
import { savedApplicationState } from "./saved-application-state";
import { savedInsights } from "./saved-insights";
import { searchSavedCatalogue, type SavedCatalogue } from "./saved-scholarships";
import { savedSources } from "./saved-sources";

export { savedApplicationState, savedInsights, savedSources, searchSavedCatalogue };

let savedCatalogue: Promise<SavedCatalogue> | undefined;

async function loadSnapshot(path: string) {
  const response = await fetch(path, {
    cache: "no-store",
    signal: AbortSignal.timeout(8000),
  });
  if (response.status !== 200) throw new Error();
  const snapshot: SavedCatalogue = await response.json();
  if (
    snapshot.version !== 1 ||
    !Number.isFinite(Date.parse(snapshot.generated_at)) ||
    !Array.isArray(snapshot.items) ||
    !snapshot.items.length
  ) throw new Error();
  return snapshot;
}

function getSavedCatalogue() {
  savedCatalogue ??= loadSnapshot("/api/catalogue")
    .catch(() => loadSnapshot("/data/catalogue.json"))
    .catch(() => {
      savedCatalogue = undefined;
      throw new Error("تعذر تحميل الفهرس المحفوظ. حاول مجددًا.");
    });
  return savedCatalogue;
}

export async function refreshSavedCatalogue() {
  if (!savedCatalogue) return false;
  const before = await savedCatalogue;
  const next = await loadSnapshot("/api/catalogue");
  if (Date.parse(next.generated_at) <= Date.parse(before.generated_at)) return false;
  savedCatalogue = Promise.resolve(next);
  return true;
}

export async function requestSaved<T>(path: string): Promise<T> {
  const [route, search] = path.split("?", 2);
  if (route === "/meta") {
    const metadata: Metadata = {
      countries: Object.entries(register.countries).map(([code, { name }]) => ({
        code,
        name,
      })),
      fields: Object.keys(fieldLabels),
      degrees: Object.keys(degreeLabels) as Metadata["degrees"],
    };
    return metadata as T;
  }

  const snapshot = await getSavedCatalogue();
  if (route.startsWith("/scholarships/")) {
    const id = decodeURIComponent(route.slice("/scholarships/".length));
    const record = snapshot.items.find((item) => item.id === id);
    if (!record) throw new Error("المنحة غير موجودة في الفهرس المحفوظ");
    return {
      ...record,
      application_state: savedApplicationState(record, Date.now()),
    } as T;
  }
  if (route === "/scholarships" || route === "/map") {
    const results = searchSavedCatalogue(snapshot, new URLSearchParams(search));
    return (route === "/map" ? results.map : results) as T;
  }
  if (route === "/insights") {
    return {
      ready: true,
      data: savedInsights(snapshot, new URLSearchParams(search)),
    } as T;
  }
  if (route === "/sources") {
    return (snapshot.activity
      ? { ...snapshot.activity, saved_at: snapshot.generated_at }
      : savedSources(snapshot)) as T;
  }
  throw new Error("هذه الخدمة متاحة في النسخة المحلية");
}
