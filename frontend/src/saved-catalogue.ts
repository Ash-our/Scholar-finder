import {
  publicActivity,
  publicCatalogue,
} from "../scripts/public-catalogue.mjs";
import { degreeLabels, fieldLabels } from "./labels";
import register from "../../data/countries.json";
import type { Metadata } from "./types";
import { savedApplicationState } from "./saved-application-state";
import { savedInsights } from "./saved-insights";
import {
  searchSavedCatalogue,
  type SavedCatalogue,
} from "./saved-scholarships";
import { savedSources } from "./saved-sources";

export {
  savedApplicationState,
  savedInsights,
  savedSources,
  searchSavedCatalogue,
};

const api = "/api/catalogue";
const packaged = "/data/catalogue.json";
let savedCatalogue: SavedCatalogue | undefined;
let pending: Promise<boolean> | undefined;

async function loadSnapshot(path: string) {
  const response = await fetch(path, {
    cache: path === api ? "no-store" : "no-cache",
    signal: AbortSignal.timeout(8000),
  });
  if (response.status !== 200) throw new Error();
  const value = await response.json();
  const snapshot = publicCatalogue(value);
  if (path === api && value.activity) {
    snapshot.activity = publicActivity(value.activity);
  }
  return snapshot;
}

async function selectLatest() {
  // A successful API response can predate the catalogue packaged with Pages.
  const results = await Promise.allSettled([
    loadSnapshot(api),
    loadSnapshot(packaged),
  ]);
  const before = savedCatalogue;
  for (const result of results) {
    if (result.status === "rejected") continue;
    const next = result.value;
    if (
      !savedCatalogue ||
      Date.parse(next.generated_at) > Date.parse(savedCatalogue.generated_at)
    ) {
      savedCatalogue = next;
    }
  }
  return savedCatalogue !== before;
}

function checkSnapshots() {
  pending ??= selectLatest().finally(() => {
    pending = undefined;
  });
  return pending;
}

async function getSavedCatalogue() {
  if (!savedCatalogue) await checkSnapshots();
  if (!savedCatalogue)
    throw new Error("تعذر تحميل الفهرس المحفوظ. حاول مجددًا.");
  return savedCatalogue;
}

export async function refreshSavedCatalogue() {
  return savedCatalogue ? checkSnapshots() : false;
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
    return (
      snapshot.activity
        ? { ...snapshot.activity, saved_at: snapshot.generated_at }
        : savedSources(snapshot)
    ) as T;
  }
  throw new Error("هذه الخدمة متاحة في النسخة المحلية");
}
