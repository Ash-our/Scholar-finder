import { publicCatalogue, publicActivity } from "../../frontend/scripts/public-catalogue.mjs";

const headers = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
};
const limit = 1_850_000;
const result = (status) => new Response(null, { status, headers });

async function publisher(request, db) {
  const auth = request.headers.get("Authorization");
  if (!/^Bearer [a-f0-9]{64}$/.test(auth)) return null;
  const token = new TextEncoder().encode(auth.slice(7));
  const hash = await crypto.subtle.digest("SHA-256", token);
  const device = Array.from(new Uint8Array(hash), n => n.toString(16).padStart(2, "0")).join("");
  return db.prepare("SELECT device FROM publishers WHERE device = ?").bind(device).first();
}

function observed(item) {
  return Math.max(Date.parse(item.fetched_at), Date.parse(item.updated_at) || 0);
}

function combine(current, incoming) {
  const next = publicCatalogue(incoming);
  next.activity = publicActivity(incoming.activity);
  const prior = JSON.parse(current.body);
  const records = new Map(prior.items.map(item => [item.id, item]));
  for (const item of next.items) {
    const old = records.get(item.id);
    if (!old || observed(item) > observed(old)) records.set(item.id, item);
  }
  next.items = [...records.values()];
  const lastCollection = (data) => Date.parse(data.activity?.schedule?.run_started_at) || 0;
  if (lastCollection(prior) > lastCollection(next)) next.activity = prior.activity;
  next.generated_at = new Date().toISOString();
  return JSON.stringify(next);
}

export async function onRequest({ request, env }) {
  const db = env.CATALOGUE;
  if (!db) return result(503);
  if (request.method === "GET") {
    const row = await db.prepare("SELECT body FROM catalogue WHERE id = 1 AND revision > 0").first();
    return row ? new Response(row.body, { headers }) : result(204);
  }
  if (!["HEAD", "PUT"].includes(request.method)) return result(405);
  const approved = await publisher(request, db);
  if (!approved) return result(403);
  if (request.method === "HEAD") return result(204);
  if (request.headers.get("Content-Type") !== "application/json") return result(415);
  const size = Number(request.headers.get("Content-Length"));
  if (!size || size > limit) return result(413);
  const current = await db.prepare("SELECT revision, body FROM catalogue WHERE id = 1").first();
  if (!current) return result(503);
  let body;
  try {
    body = combine(current, await request.json());
  } catch {
    return result(400);
  }
  if (new TextEncoder().encode(body).length > limit) return result(413);
  const write = await db.prepare(
    "UPDATE catalogue SET body = ?, revision = revision + 1 WHERE id = 1 AND revision = ? AND EXISTS (SELECT 1 FROM publishers WHERE device = ?)"
  ).bind(body, current.revision, approved.device).run();
  return result(write.meta.changes === 1 ? 204 : 409);
}
