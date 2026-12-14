import type { Profile } from "./types";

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
