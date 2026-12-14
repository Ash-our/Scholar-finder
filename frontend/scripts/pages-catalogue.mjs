import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";

import { publicCatalogue } from "./public-catalogue.mjs";
export { publicCatalogue };

export const repository = new URL("../../", import.meta.url);
export const reviewedFile = new URL("data/pages-catalogue.json", repository);
export const maxAssetBytes = 25 * 1024 * 1024;

export function readReviewedCatalogue(source) {
  const reviewed = JSON.parse(source);
  const catalogue = publicCatalogue(reviewed);
  if (reviewed.sha256 !== checksum(catalogue)) {
    throw new Error("Reviewed catalogue does not match its recorded SHA-256");
  }
  return catalogue;
}

export async function readPagesCatalogue() {
  try {
    return readReviewedCatalogue(await readFile(reviewedFile, "utf8"));
  } catch (error) {
    if (error.code !== "ENOENT") throw error;
  }
  const manifest = JSON.parse(
    await readFile(new URL("data/catalogue-manifest.json", repository), "utf8"),
  );
  const seed = await readFile(new URL("data/sample.jsonl", repository));
  if (createHash("sha256").update(seed).digest("hex") !== manifest.sha256) {
    throw new Error("Initial catalogue does not match its recorded SHA-256");
  }
  const items = seed
    .toString("utf8")
    .trim()
    .split(/\r?\n/)
    .map((line) => JSON.parse(line));
  if (items.length !== manifest.records)
    throw new Error("Initial catalogue count does not match its manifest");
  return publicCatalogue({
    version: 1,
    generated_at: manifest.snapshot_at,
    items,
  });
}

function checksum({ version, generated_at, items }) {
  return createHash("sha256")
    .update(JSON.stringify({ version, generated_at, items }))
    .digest("hex");
}

export function serializeCatalogue(
  catalogue,
  { includeChecksum = false } = {},
) {
  const { version, generated_at, items } = catalogue;
  const manifest = includeChecksum
    ? `  "sha256": "${checksum(catalogue)}",\n`
    : "";
  return `{
  "version": ${version},
  "generated_at": ${JSON.stringify(generated_at)},
${manifest}  "items": [
${items.map((item) => `    ${JSON.stringify(item)}`).join(",\n")}
  ]
}\n`;
}
