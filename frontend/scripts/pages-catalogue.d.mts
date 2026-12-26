import type { SavedCatalogue } from "../src/saved-scholarships";

export function serializeCatalogue(
  catalogue: SavedCatalogue,
  options?: { includeChecksum?: boolean },
): string;
