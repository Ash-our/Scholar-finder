import { createHash } from "node:crypto";
import { copyFile, mkdir, readFile, stat, writeFile } from "node:fs/promises";
import {
  maxAssetBytes,
  readPagesCatalogue,
  repository,
  serializeCatalogue,
} from "./pages-catalogue.mjs";
import { createSourceArchive } from "./pages-source-archive.mjs";
import { buildWindowsLauncher } from "./build-windows-launcher.mjs";

const output = new URL("frontend/dist-pages/", repository);
const catalogue = serializeCatalogue(await readPagesCatalogue());
if (Buffer.byteLength(catalogue) > maxAssetBytes)
  throw new Error("Public catalogue exceeds the Pages asset limit of 25 MiB");

await mkdir(new URL("data/", output), { recursive: true });
const downloads = new URL("downloads/", output);
await mkdir(downloads, { recursive: true });
const archive = new URL("scholar-finder.zip", downloads);
const commit = createSourceArchive(archive);
if ((await stat(archive)).size > maxAssetBytes)
  throw new Error("Project ZIP exceeds the Pages asset limit of 25 MiB");
await buildWindowsLauncher(archive, downloads, commit);
const sha256 = createHash("sha256").update(await readFile(archive)).digest("hex");

await Promise.all([
  copyFile(
    new URL("scripts/scholar-finder-linux.py", repository),
    new URL("scholar-finder-linux.py", downloads),
  ),
  writeFile(new URL("linux-launcher.json", downloads), JSON.stringify({ commit, sha256 })),
  writeFile(new URL("_routes.json", output), JSON.stringify({
    version: 1, include: ["/api/catalogue"], exclude: [],
  })),
  writeFile(new URL("data/catalogue.json", output), catalogue, "utf8"),
  writeFile(
    new URL("_headers", output),
    `/data/catalogue.json
  Cache-Control: no-cache
/downloads/windows-launcher.json
  Cache-Control: no-store
/downloads/scholar-finder-windows.exe
  Cache-Control: no-store
  Content-Disposition: attachment; filename="scholar-finder-windows.exe"
/downloads/linux-launcher.json
  Cache-Control: no-store
/downloads/scholar-finder-linux.py
  Cache-Control: no-store
  Content-Type: text/x-python; charset=utf-8
  Content-Disposition: attachment; filename="scholar-finder-linux.py"
/downloads/scholar-finder.zip
  Cache-Control: no-cache
  Content-Disposition: attachment; filename="scholar-finder.zip"
`,
    "utf8",
  ),
]);
console.log("Prepared the saved catalogue and local project ZIP for Pages.");
