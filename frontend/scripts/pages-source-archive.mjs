import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { repository } from "./pages-catalogue.mjs";

const sourcePaths = [
  ".dockerignore",
  ".env.example",
  ".gitattributes",
  ".gitignore",
  "README.md",
  "Open-Website.cmd",
  "build.sbt",
  "docker-compose.yml",
  "benchmarks",
  "data",
  "docs",
  "frontend",
  "functions",
  "infra",
  "project",
  "scala",
  "scripts",
  "tests",
];
const privateFolders = new Set([
  ".runtime",
  ".bloop",
  ".git",
  ".aws",
  ".ssh",
  ".wrangler",
  "node_modules",
]);
const credentialName =
  /(?:^|[._-])(?:credentials?|tokens?|secrets?|private[-_]?key)(?:[._-]|$)/i;
const keyFile = /\.(?:key|pem|p12|pfx|ppk)$/i;
const sshKeyName = /^id_(?:rsa|dsa|ecdsa|ed25519)$/i;

export function includeSourcePath(path) {
  if (path === ".env.example") return true;
  if (path === "project/metals.sbt") return false;
  if (path === "data/pages-catalogue.json" || path.includes("\\")) return false;
  const parts = path.toLowerCase().split("/");
  return !parts.some(
    (part) =>
      privateFolders.has(part) ||
      part === "catalogue.device" ||
      part === "saved-catalogue.json" ||
      part === ".envrc" ||
      /^\.env(?:[._-]|$)/.test(part) ||
      credentialName.test(part) ||
      keyFile.test(part) ||
      sshKeyName.test(part),
  );
}

export function createSourceArchive(output) {
  const cwd = fileURLToPath(repository);
  const commit = execFileSync("git", ["rev-parse", "--verify", "HEAD"], {
    cwd,
    encoding: "utf8",
  }).trim();
  const tree = execFileSync(
    "git",
    ["ls-tree", "-r", "-z", "--name-only", commit, "--", ...sourcePaths],
    { cwd, encoding: "utf8" },
  );
  const excluded = tree
    .split("\0")
    .filter((path) => path && !includeSourcePath(path));
  execFileSync(
    "git",
    [
      "archive",
      "--format=zip",
      "--prefix=scholar-finder/",
      "-o",
      fileURLToPath(output),
      commit,
      "--",
      ...sourcePaths,
      ...excluded.map((path) => `:(exclude,literal)${path}`),
    ],
    { cwd, stdio: "inherit" },
  );
  return commit;
}
