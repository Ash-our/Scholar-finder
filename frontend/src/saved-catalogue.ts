import {
  publicActivity,
  publicCatalogue,
} from "../scripts/public-catalogue.mjs";
import { degreeLabels, fieldLabels } from "./labels";
import register from "../../data/countries.json";
import type { Metadata } from "./types";
import { savedApplicationState } from "./saved-application-state";
import { reviewedPartners, withSources } from "./saved-pairs";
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
const reviewedGit =
  "https://raw.githubusercontent.com/Ash-our/Scholar-finder/main/data/pages-catalogue.json";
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

async function loadReviewedGit() {
  const response = await fetch(reviewedGit, {
    credentials: "omit",
    referrerPolicy: "no-referrer",
    redirect: "error",
    signal: AbortSignal.timeout(5000),
  });
  if (response.status !== 200) throw new Error();
  const value = await response.json();
  // Match the Pages build checksum over the normalized public fields only.
  const snapshot = publicCatalogue(value);
  const bytes = new TextEncoder().encode(JSON.stringify(snapshot));
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  const checksum = Array.from(new Uint8Array(digest), (byte) =>
    byte.toString(16).padStart(2, "0"),
  ).join("");
  if (value.sha256 !== checksum)
    throw new Error("Invalid Git catalogue checksum");
  return snapshot;
}

async function selectLatest() {
  // A successful API response can predate the catalogue packaged with Pages.
  const results = await Promise.allSettled([
    loadSnapshot(api),
    loadSnapshot(packaged),
    loadReviewedGit(),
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
    const now = Date.now();
    return withSources(
      { ...record, application_state: savedApplicationState(record, now) },
      reviewedPartners(snapshot.items),
      now,
    ) as T;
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
