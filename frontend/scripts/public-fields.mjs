export function string(value, name, { optional = false, nonempty = false } = {}) {
  if (value == null && optional) return null;
  if (typeof value !== "string" || (nonempty && !value.trim())) {
    throw new Error(
      `${name} must be ${nonempty ? "a non-empty string" : "a string"}`,
    );
  }
  return value;
}

export function timestamp(value, name, optional = false) {
  const date = string(value, name, { optional, nonempty: true });
  if (date === null) return null;
  const basicDate = /^(\d{4})(\d{2})(\d{2})$/.exec(date);
  // Scala treats these two legacy spellings as a local midnight, with no
  // whole-day deadline semantics. Normalize them for the browser clock.
  let portable = basicDate
    ? `${basicDate[1]}-${basicDate[2]}-${basicDate[3]}T00:00:00`
    : date.replace(/^(\d{4}-\d{2}-\d{2})Z$/, "$1T00:00:00").replace(" ", "T");
  portable = portable.replace(/(T.+[+-]\d{2})$/, "$1:00");
  if (!Number.isFinite(Date.parse(portable))) {
    throw new Error(`${name} must be a valid date`);
  }
  return portable;
}

export function safeLink(value, name, optional = false) {
  const link = string(value, name, { optional, nonempty: true });
  if (link === null) return null;
  let parsed;
  try {
    parsed = new URL(link);
  } catch {
    throw new Error(`${name} must be an absolute URL`);
  }
  if (
    !["http:", "https:"].includes(parsed.protocol) ||
    parsed.username ||
    parsed.password
  ) {
    throw new Error(`${name} must be an HTTP(S) URL without credentials`);
  }
  return link;
}

const validTimeZones = new Set();

export function timeZone(value) {
  const zone = string(value, "deadline_timezone", {
    optional: true,
    nonempty: true,
  });
  if (zone === null || validTimeZones.has(zone)) return zone;
  try {
    if (/^[+-]/.test(zone)) throw new Error("Offset is not an IANA name");
    new Intl.DateTimeFormat("en", { timeZone: zone });
    validTimeZones.add(zone);
  } catch {
    throw new Error(
      "deadline_timezone must be an IANA time zone supported in the browser",
    );
  }
  return zone;
}

export function number(value, name, minimum, maximum, optional = false) {
  if (value == null && optional) return null;
  if (!Number.isFinite(value) || value < minimum || value > maximum) {
    throw new Error(`${name} is outside its permitted range`);
  }
  return value;
}

export function strings(value, name) {
  if (!Array.isArray(value)) throw new Error(`${name} must be an array`);
  return value.map((item) => string(item, name, { nonempty: true }));
}

export function choice(value, name, allowed, optional = false) {
  if (value == null && optional) return null;
  if (!allowed.includes(value)) throw new Error(`Invalid ${name}`);
  return value;
}
