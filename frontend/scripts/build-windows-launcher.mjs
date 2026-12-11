import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import {
  mkdir,
  mkdtemp,
  readFile,
  rmdir,
  stat,
  unlink,
  writeFile,
} from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { maxAssetBytes, repository } from "./pages-catalogue.mjs";

export async function buildWindowsLauncher(
  projectArchive,
  outputDirectory,
  commit,
) {
  let release = { available: false };
  if (process.platform === "win32") {
    const framework = path.join(
      process.env.SystemRoot || "C:\\Windows",
      "Microsoft.NET",
      "Framework64",
      "v4.0.30319",
    );
    const executable = fileURLToPath(
      new URL("scholar-finder-windows.exe", outputDirectory),
    );
    const source = fileURLToPath(
      new URL("scripts/windows-launcher/ScholarFinderLauncher.cs", repository),
    );
    const updater = fileURLToPath(
      new URL("scripts/windows-launcher/ScholarFinderUpdate.cs", repository),
    );
    const workRoot = fileURLToPath(new URL(".runtime/", repository));
    await mkdir(workRoot, { recursive: true });
    const work = await mkdtemp(path.join(workRoot, "windows-launcher-"));
    const checksumFile = path.join(work, "payload.sha256");
    const packageSha256 = createHash("sha256")
      .update(await readFile(projectArchive))
      .digest("hex");
    await writeFile(checksumFile, packageSha256, { encoding: "utf8", flag: "wx" });
    try {
      execFileSync(
        path.join(framework, "csc.exe"),
        [
          "/nologo",
          "/target:exe",
          "/platform:x64",
          "/codepage:65001",
          "/optimize+",
          "/warnaserror+",
          `/out:${executable}`,
          `/reference:${path.join(framework, "System.IO.Compression.dll")}`,
          `/reference:${path.join(framework, "System.Runtime.Serialization.dll")}`,
          `/reference:${path.join(framework, "System.Windows.Forms.dll")}`,
          `/resource:${fileURLToPath(projectArchive)},scholar-finder.zip`,
          `/resource:${checksumFile},scholar-finder.zip.sha256`,
          source,
          updater,
        ],
        { stdio: "inherit" },
      );
      execFileSync(executable, ["--verify"], { stdio: "inherit" });
      if ((await stat(executable)).size > maxAssetBytes) {
        throw new Error("Windows launcher exceeds the Pages asset limit");
      }
    } finally {
      await unlink(checksumFile);
      await rmdir(work);
    }
    const launcherSha256 = createHash("sha256")
      .update(await readFile(executable))
      .digest("hex");
    release = { available: true, commit, packageSha256, launcherSha256 };
  }
  await writeFile(
    new URL("windows-launcher.json", outputDirectory),
    `${JSON.stringify(release)}\n`,
    "utf8",
  );
}
