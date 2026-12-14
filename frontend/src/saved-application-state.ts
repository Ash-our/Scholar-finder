import type { Scholarship, Status } from "./types";

const dateOnly = /^\d{4}-\d{2}-\d{2}$/;
const zoned = /(?:Z|[+-]\d{2}:?\d{2})$/i;
const clockFormats = new Map<string, Intl.DateTimeFormat>();

function localClock(now: number, timezone: string): string {
  let formatter = clockFormats.get(timezone);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat("sv-SE", {
      timeZone: timezone,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      fractionalSecondDigits: 3,
      hourCycle: "h23",
    });
    clockFormats.set(timezone, formatter);
  }
  return formatter.format(now).replace(" ", "T");
}

export function compareToNow(value: string, now: number, timezone: string): number {
  if (!dateOnly.test(value) && zoned.test(value))
    return Date.parse(value) - now;
  const local = localClock(now, timezone);
  if (dateOnly.test(value)) return value.localeCompare(local.slice(0, 10));
  const normalized = value.replace(" ", "T");
  const timestamp = Date.parse(`${normalized}Z`);
  return Number.isFinite(timestamp) ? timestamp - Date.parse(`${local}Z`) : NaN;
}

export function savedApplicationState(
  record: Scholarship,
  now: number,
): Status {
  const timezone = record.deadline_timezone || "UTC";
  const {
    reported_status,
    deadline,
    opens_at,
    deadline_confidence,
    open_evidence,
  } = record;
  if (
    reported_status === "closed" ||
    (deadline &&
      deadline_confidence === "confirmed" &&
      compareToNow(deadline, now, timezone) < 0)
  )
    return "closed";
  if (opens_at && compareToNow(opens_at, now, timezone) > 0) return "upcoming";

  const verified = record.official_verified_at
    ? Date.parse(record.official_verified_at)
    : NaN;
  if (
    !Number.isFinite(verified) ||
    verified > now + 300_000 ||
    verified < now - 7 * 86_400_000 ||
    !record.official_url ||
    !record.identity_resolved
  )
    return "unverified";
  if (reported_status === "upcoming") return "upcoming";
  if (
    reported_status === "open" &&
    (open_evidence === "accepting_applications" || open_evidence === "rolling")
  )
    return "open";
  if (
    open_evidence === "date_window" &&
    opens_at &&
    deadline &&
    deadline_confidence === "confirmed"
  )
    return "open";
  return "unverified";
}

export function dateKey(value: string | null) {
  return value ? Date.parse(value) : 0;
}
