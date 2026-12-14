import type { Scholarship } from "./types";

export function summarizeCollection(records: Scholarship[]) {
  const sourceCounts = new Map<string, number>();
  const dailyCounts = new Map<string, Map<string, number>>();
  let latest = 0;
  let missingDates = 0;

  const timestamps = records
    .map(record => Date.parse(record.fetched_at))
    .filter(Number.isFinite)
    .map(time => new Date(time).toISOString());

  const distinctDays = new Set(timestamps.map(t => t.slice(0, 10)));
  const distinctHours = new Set(timestamps.map(t => t.slice(0, 13)));

  const granularity =
    distinctDays.size > 1 ? "day" :
    distinctHours.size > 1 ? "hour" : "minute";

  for (const record of records) {
    const source = record.source_id || "Unknown";

    sourceCounts.set(source, (sourceCounts.get(source) ?? 0) + 1);

    const time = Date.parse(record.fetched_at);

    if (!Number.isFinite(time)) {
      missingDates++;
      continue;
    }

    latest = Math.max(latest, time);
    const iso = new Date(time).toISOString();

    const day = granularity === "day"
      ? iso.slice(0, 10)
      : granularity === "hour"
        ? iso.slice(0, 13).replace("T", " ") + ":00"
        : iso.slice(0, 16).replace("T", " ");

    if (!dailyCounts.has(day)) {
      dailyCounts.set(day, new Map());
    }

    const counts = dailyCounts.get(day)!;
    counts.set(source, (counts.get(source) ?? 0) + 1);
  }

  const totals = [...sourceCounts.entries()]
    .map(([name, value]) => ({ name, value }))
    .sort((a, b) => b.value - a.value);

  const sources = totals.map(row => row.name);

  const timeline = [...dailyCounts.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([date, counts]) => ({
      date,
      total: [...counts.values()].reduce((a, b) => a + b, 0),
      ...Object.fromEntries(
        sources.map((source, index) => [
          `source${index}`, counts.get(source) ?? 0
        ])
      )
    }));

  return { totals, sources, timeline, latest, missingDates, granularity };
}
