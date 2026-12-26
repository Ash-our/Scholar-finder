import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdtemp, readFile, rename, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import {
  maxAssetBytes, publicCatalogue, readReviewedCatalogue, repository, reviewedFile, serializeCatalogue,
} from "./pages-catalogue.mjs";

const fields = new Set([
  "id", "official_verified_at", "official_url", "open_evidence", "reported_status",
  "verification_note", "identity_resolved", "opens_at", "deadline", "deadline_text",
  "deadline_timezone", "deadline_confidence",
]);

export function applyChecks(previous, changes, started, finished) {
  const pending = new Map();
  for (const change of changes) {
    if (pending.has(change.id) || Object.keys(change).some(key => !fields.has(key))) {
      throw new Error("Duplicate update or unexpected verification field");
    }
    if (change.official_verified_at !== null) {
      const readAt = Date.parse(change.official_verified_at);
      if (!(started <= readAt && readAt <= finished) || !change.official_url?.startsWith("https://")
          || !change.open_evidence || change.reported_status !== "open" || !change.identity_resolved) {
        throw new Error("A new verification must include fresh official evidence");
      }
    } else if (change.open_evidence || change.reported_status === "open") {
      throw new Error("Missing verification for an open call");
    }
    pending.set(change.id, change);
  }
  const items = previous.items.map(item => {
    const update = pending.get(item.id);
    if (!update) return item;
    pending.delete(item.id);
    return { ...item, ...update };
  });
  if (pending.size) throw new Error("Unknown scholarship in verification results");
  if (!changes.length) return previous;
  if (finished <= Date.parse(previous.generated_at)) throw new Error("Snapshot clock moved backwards");
  return publicCatalogue({ ...previous, generated_at: new Date(finished).toISOString(), items });
}

async function refresh() {
  const source = await readFile(reviewedFile, "utf8");
  const previous = readReviewedCatalogue(source);
  const dir = await mkdtemp(join(tmpdir(), "scholar-finder-"));
  const temporary = new URL("data/pages-catalogue-" + randomUUID() + ".tmp", repository);
  try {
    const classpath = await readFile(new URL("target/runtime-classpath.txt", repository), "utf8");
    const input = join(dir, "input.json");
    const output = join(dir, "changes.json");
    await writeFile(input, JSON.stringify(previous));
    const started = Date.now();
    execFileSync("java", ["-Xmx768m", "-cp", classpath.trim(),
      "scholarshipmap.collectors.FallbackRefresh", input, output],
      { cwd: repository, stdio: "inherit", timeout: 20 * 60_000 });
    const changes = JSON.parse(await readFile(output, "utf8"));
    const next = applyChecks(previous, changes, started, Date.now());
    if (next === previous) return;
    const bytes = serializeCatalogue(next, { includeChecksum: true });
    if (Buffer.byteLength(bytes) > maxAssetBytes) throw new Error("Pages asset too large");
    readReviewedCatalogue(bytes);
    if (await readFile(reviewedFile, "utf8") !== source) throw new Error("Catalogue changed during refresh");
    await writeFile(temporary, bytes, { flag: "wx" });
    await rename(temporary, reviewedFile);
    console.log("Rechecked " + changes.length + " of " + next.items.length + " listings.");
  } finally {
    await rm(temporary, { force: true });
    await rm(dir, { recursive: true, force: true });
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await refresh();
}
