import { choice, safeLink, string, timestamp } from "./public-fields.mjs";

function count(value) {
  if (!Number.isSafeInteger(value) || value < 0) throw new Error("Invalid count");
  return value;
}

export function publicActivity({ sources, streaming, schedule }) {
  if (!Array.isArray(sources) || !sources.length || sources.length > 200)
    throw new Error("Invalid sources");
  return {
    sources: sources.map(({ id, name, adapter, note, url, last_run: run }) => ({
      id: string(id, "source.id", { nonempty: true }),
      name: string(name, "source.name", { nonempty: true }),
      url: safeLink(url, "source.url"),
      adapter: adapter === true,
      note: string(note, "source.note", { optional: true }),
      last_run: run && {
        status: choice(run.status, "status", ["ok", "partial", "error", "running"]),
        last_success_at: timestamp(run.last_success_at, "last_success_at", true),
        last_started_at: timestamp(run.last_started_at, "last_started_at", true),
        records: run.records == null ? undefined : count(run.records),
        verification_deferred: run.verification_deferred == null
          ? undefined
          : count(run.verification_deferred),
      },
    })),
    schedule: schedule && {
      status: choice(schedule.status, "schedule", ["running", "finished", "waiting"]),
      interval_seconds: count(schedule.interval_seconds),
      run_started_at: timestamp(schedule.run_started_at, "run_started_at"),
      last_finished_at: timestamp(schedule.last_finished_at, "last_finished_at", true),
      next_run_at: null,
      scheduler_connected: false,
    },
    streaming: streaming && {
      processed_events: count(streaming.processed_events),
      invalid_events: count(streaming.invalid_events),
      windows: streaming.windows.slice(0, 12).map((row) => ({
        source_id: string(row.source_id, "source_id"),
        event_type: choice(row.event_type, "event_type", ["discovered", "updated", "closed"]),
        window_start: timestamp(row.window_start, "window_start"),
        window_end: timestamp(row.window_end, "window_end"),
        updated_at: timestamp(row.updated_at, "updated_at"),
        count: count(row.count),
      })),
    },
  };
}
