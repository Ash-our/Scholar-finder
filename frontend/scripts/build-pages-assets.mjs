import { mkdir, stat, writeFile } from "node:fs/promises";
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
createSourceArchive(archive);
if ((await stat(archive)).size > maxAssetBytes)
  throw new Error("Project ZIP exceeds the Pages asset limit of 25 MiB");
await buildWindowsLauncher(archive, downloads);

await Promise.all([
  writeFile(new URL("data/catalogue.json", output), catalogue, "utf8"),
  writeFile(
    new URL("_headers", output),
    '/data/catalogue.json\n  Cache-Control: no-cache\n/downloads/windows-launcher.json\n  Cache-Control: no-cache\n/downloads/scholar-finder-windows.exe\n  Cache-Control: no-cache\n  Content-Disposition: attachment; filename="scholar-finder-windows.exe"\n/downloads/scholar-finder.zip\n  Cache-Control: no-cache\n  Content-Disposition: attachment; filename="scholar-finder.zip"\n',
    "utf8",
  ),
]);
console.log("Prepared the saved catalogue and local project ZIP for Pages.");
