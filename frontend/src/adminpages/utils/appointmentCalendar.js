import { Temporal } from "temporal-polyfill";
import { SALON_TIME_ZONE, getCurrentDateTime } from "../../api/dataParser";

export const calendarViews = { day: "timeGridDay", week: "timeGridWeek", month: "dayGridMonth" };
const workdayMarginMinutes = 60;
const weekdayNames = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];

export function normalizeCalendarLocation(params, today, width) {
  const view = params.get("view");
  const rawDate = params.get("date");
  let date = today;
  if (/^\d{4}-\d{2}-\d{2}$/.test(rawDate ?? "") && rawDate >= "1001-01-01" && rawDate < "9999-01-01") {
    try {
      date = Temporal.PlainDate.from(rawDate).toString();
    } catch {
      // Invalid calendar dates fall back to today.
    }
  }
  return { view: Object.hasOwn(calendarViews, view) ? view : width < 720 ? "day" : "week", date };
}

export function stepCalendarDate(date, view, step) {
  const units = { day: "days", week: "weeks", month: "months" };
  return Temporal.PlainDate.from(date).add({ [units[view]]: step }).toString();
}

function monday(date) {
  return date.subtract({ days: date.dayOfWeek - 1 });
}

export function calendarPeriod(date, view) {
  const anchor = Temporal.PlainDate.from(date);
  const start = view === "month" ? anchor.with({ day: 1 }) : view === "week" ? monday(anchor) : anchor;
  const end = Temporal.PlainDate.from(stepCalendarDate(start.toString(), view, 1));
  const from = view === "month" ? monday(start) : start;
  const last = end.subtract({ days: 1 });
  const to = view === "month" ? last.add({ days: 8 - last.dayOfWeek }) : end;
  return { from: from.toString(), to: to.toString(), start: start.toString(), last: last.toString() };
}

export function dateFromCalendar(date) {
  return getCurrentDateTime(date).slice(0, 10);
}

export function calendarTitle(period, view, locale) {
  const utcDate = (date) => new Date(date + "T00:00:00Z");
  const options = { timeZone: "UTC", month: "long", year: "numeric" };
  if (view !== "month") options.day = "numeric";
  if (view === "day") options.weekday = "long";
  const formatter = new Intl.DateTimeFormat(locale, options);
  const title = view === "week"
    ? formatter.format(utcDate(period.start)) + " – " + formatter.format(utcDate(period.last))
    : formatter.format(utcDate(period.start));
  return title.charAt(0).toLocaleUpperCase(locale) + title.slice(1);
}

export const timeMinutes = (time) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
export const timeLabel = (minutes) => String(Math.floor(minutes / 60)).padStart(2, "0")
  + ":" + String(minutes % 60).padStart(2, "0");

export function hoursForDate(schedule, date) {
  return schedule?.[weekdayNames[Temporal.PlainDate.from(date).dayOfWeek - 1]];
}

export function timelineBounds(period, schedule, appointments) {
  let open = 1440;
  let close = 0;
  let first = 1440;
  let last = 0;
  function includeHours(hours) {
    if (hours?.open && hours?.close) {
      open = Math.min(open, timeMinutes(hours.open));
      close = Math.max(close, timeMinutes(hours.close));
    }
  }
  for (let date = period.from; date < period.to; date = stepCalendarDate(date, "day", 1)) {
    includeHours(hoursForDate(schedule, date));
    for (const appointment of appointments) {
      if (appointment.appointmentStatus === "ANULOWANE") continue;
      const start = appointment.start;
      const end = appointment.blockedUntil;
      if (start.slice(0, 10) > date || end <= date + "T00:00:00") continue;
      first = Math.min(first, start < date ? 0 : timeMinutes(start.slice(11)));
      last = Math.max(last, end.slice(0, 10) > date ? 1440 : timeMinutes(end.slice(11)) + (/[1-9]/.test(end.slice(16)) ? 1 : 0));
    }
  }
  if (open === 1440) Object.values(schedule ?? {}).forEach(includeHours);
  if (open === 1440) return { min: 0, max: 1440, opening: 0 };
  return {
    min: Math.max(0, Math.floor(Math.min(first, open - workdayMarginMinutes) / 15) * 15),
    max: Math.min(1440, Math.ceil(Math.max(last, close + workdayMarginMinutes) / 15) * 15),
    opening: Math.min(open, first),
  };
}

export function hasSkippedTime(appointment, timeZone = SALON_TIME_ZONE) {
  return [appointment.start, appointment.end, appointment.blockedUntil].some((value) => {
    const local = Temporal.PlainDateTime.from(value);
    return !local.toZonedDateTime(timeZone).toPlainDateTime().equals(local);
  });
}

export function calendarEvents(appointments, view, compactMonth, timeZone, period) {
  if (view === "month" && compactMonth) return [];
  return appointments.flatMap((appointment) => {
    if (appointment.appointmentStatus === "ANULOWANE" && view !== "month") {
      const markers = [];
      const startDay = appointment.start.slice(0, 10);
      let day = period && period.from > startDay ? period.from : startDay;
      while ((!period || day < period.to) && day + "T00:00:00" < appointment.end) {
        markers.push({ id: appointment.id + ":" + day, start: day, allDay: true,
          interactive: true, title: appointment.customerDisplayName ?? "",
          extendedProps: { appointment, visitStart: appointment.start } });
        day = stepCalendarDate(day, "day", 1);
      }
      return markers;
    }
    if (view !== "month" && hasSkippedTime(appointment, timeZone)) return [];
    const visit = { startEditable: Boolean(appointment.canReschedule), id: appointment.id, start: appointment.start, end: appointment.end,
      title: appointment.customerDisplayName ?? "", interactive: true, extendedProps: { appointment, visitStart: appointment.start } };
    if (appointment.appointmentStatus === "ANULOWANE" || view === "month" || appointment.blockedUntil === appointment.end) return [visit];
    return [visit, {
      id: appointment.id + ":buffer",
      start: appointment.end,
      end: appointment.blockedUntil,
      display: "background", interactive: false,
      className: "appointment-calendar-buffer",
    }];
  });
}

export function monthCounts(period, appointments) {
  const counts = {};
  for (let date = period.from; date < period.to; date = stepCalendarDate(date, "day", 1)) {
    counts[date] = appointments.filter(({ start, end }) => start < date + "T24:00"
      && end > date + "T00:00:00").length;
  }
  return counts;
}

export function moveTimes(visit, start) {
  const time = Temporal.PlainDateTime.from(start);
  const old = Temporal.PlainDateTime.from(visit.start);
  const end = time.add(old.until(Temporal.PlainDateTime.from(visit.end)));
  const until = end.add({ minutes: visit.bufferMinutes });
  return { end: end.toString().slice(11, 16), until: until.toString().slice(11, 16) };
}
