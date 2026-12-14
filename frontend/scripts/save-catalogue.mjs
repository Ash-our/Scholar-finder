import { createHash, randomUUID } from "node:crypto";
import { rename, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { exportCatalogue } from "./export-pages-catalogue.mjs";
import { publicActivity } from "./public-catalogue.mjs";

const endpoint = "https://scholar-finder.pages.dev/api/catalogue";

export async function saveCatalogue(port, folder, token, send = fetch) {
  const address = "http://127.0.0.1:" + port;
  const signal = AbortSignal.timeout(12_000);
  const read = async (url) => {
    const response = await send(url, { signal, redirect: "error" });
    if (!response.ok) throw new Error("Local catalogue unavailable");
    return response.json();
  };
  const snapshot = await exportCatalogue(address, read);
  snapshot.activity = publicActivity(await read(new URL("/api/sources", address)));
  const body = JSON.stringify(snapshot);
  const temporary = join(folder, randomUUID() + ".tmp");
  try {
    await writeFile(temporary, body, { flag: "wx" });
    await rename(temporary, join(folder, "saved-catalogue.json"));
  } finally {
    await rm(temporary, { force: true });
  }

  const device = createHash("sha256").update(token).digest("hex");
  const headers = { Authorization: "Bearer " + token, "Content-Type": "application/json" };
  const options = { signal, headers, redirect: "error" };
  try {
    const check = await send(endpoint, { ...options, method: "HEAD" });
    if (check.status === 403) return { catalogue: "saved", device };
    if (check.status !== 204) return { catalogue: "pending" };
    const upload = await send(endpoint, { ...options, method: "PUT", body });
    if (upload.status === 204) return { catalogue: "published" };
    if (upload.status === 403) return { catalogue: "saved", device };
  } catch {
    // Keep the local snapshot if the shared service is unavailable.
  }
  return { catalogue: "pending" };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [, , port, folder] = process.argv;
  let token = "";
  for await (const chunk of process.stdin) token += chunk;
  token = token.trim();
  if (!/^[a-f0-9]{64}$/.test(token)) throw new Error("Invalid device identity");
  console.log(JSON.stringify(await saveCatalogue(port, folder, token)));
}
