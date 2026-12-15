export const SALON_TIME_ZONE = "Europe/Warsaw";

const salonClock = new Intl.DateTimeFormat("en-GB", {
  timeZone: SALON_TIME_ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

/** Return Warsaw wall-clock fields without passing through the device's DST rules. */
export function getCurrentDateTime(instant = new Date()) {
  const parts = Object.fromEntries(
    salonClock.formatToParts(instant).map(({ type, value }) => [type, value]),
  );
  return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}:${parts.second}`;
}

/** Calendar dates and LocalDateTime values have no offset and never identify an instant. */
export function isLocalDate(value) {
  return typeof value === "string" &&
    /^\d{4}-\d{2}-\d{2}(?:T\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?)?$/.test(value);
}

/** Extract form fields verbatim, including during skipped and repeated hours. */
export function getVisitFields(value) {
  const [date, time] = value.split("T");
  const [hour, minute] = time.split(":");
  return { date, hour: Number(hour), minute: Number(minute) };
}

export const formatDate = (date) => {
  const local = isLocalDate(date) ? date : getCurrentDateTime(new Date(date));
  const [day, time = "00:00:00"] = local.split("T");
  return day + " " + (time.length === 5 ? time + ":00" : time.slice(0, 8));
};

export const formatSelectedDateTime = (date, hour, minute) => {
  const formattedHour = String(hour).padStart(2, "0");
  const formattedMinute = String(minute).padStart(2, "0");

  return `${date}T${formattedHour}:${formattedMinute}:00`;
};

/**
 * Format order and visit fields as stored. UTC is only a neutral calendar for
 * Intl here, so even a skipped local hour survives without normalization.
 */
export const formatShortDate = (date, locale = "pl-PL") => {
  if (!date) return null;

  const local = isLocalDate(date);
  let value;
  if (local) {
    const [day, time = "00:00"] = date.split("T");
    const [year, month, dayOfMonth] = day.split("-").map(Number);
    const [hour, minute] = time.split(":").map(Number);
    value = new Date(Date.UTC(year, month - 1, dayOfMonth, hour, minute));
  } else {
    value = new Date(date);
  }
  return value.toLocaleDateString(locale, {
    timeZone: local ? "UTC" : SALON_TIME_ZONE,
    day: "numeric",
    month: "short",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
};

/** Format an offset-bearing refund or incident timestamp in the salon zone. */
export function formatSalonTimestamp(timestamp, locale) {
  const date = new Date(timestamp);
  if (!timestamp || !Number.isFinite(date.getTime())) return "—";

  return new Intl.DateTimeFormat(locale, {
    timeZone: SALON_TIME_ZONE,
    dateStyle: "medium",
    timeStyle: "short",
  }).format(date);
}
