import { calendarEvents, calendarPeriod, hasSkippedTime, monthCounts, normalizeCalendarLocation, timelineBounds } from "../utils/appointmentCalendar";

const hours = {
  MONDAY: { open: "09:00", close: "20:00" },
  SATURDAY: { open: "10:00", close: "18:00" },
  SUNDAY: { closed: true },
};
const visit = {
  id: "guest-order:1", start: "2026-12-28T14:30:00", end: "2026-12-28T15:05:00",
  blockedUntil: "2026-12-28T15:15:00", appointmentStatus: "NOWE",
};

describe("appointment calendar model", () => {
  it.each([
    ["2021-02-11", "2021-02-01", "2021-03-01"],
    ["2028-02-29", "2028-01-31", "2028-03-06"],
    ["2026-08-03", "2026-07-27", "2026-09-07"],
  ])("returns actual grid bounds for %s", (date, from, to) => {
    expect(calendarPeriod(date, "month")).toMatchObject({ from, to });
  });

  it("uses a Monday start across year boundaries", () => {
    expect(calendarPeriod("2027-01-02", "week")).toMatchObject({ from: "2026-12-28", to: "2027-01-04" });
  });

  it("normalizes invalid parameters without overriding a valid explicit view", () => {
    expect(normalizeCalendarLocation(new URLSearchParams("view=week&date=2026-02-30"), "2026-12-28", 320))
      .toEqual({ view: "week", date: "2026-12-28" });
    expect(normalizeCalendarLocation(new URLSearchParams(), "2026-12-28", 320)).toEqual({ view: "day", date: "2026-12-28" });
  });

  it("uses schedule margins, including a closed day and a shared weekly axis", () => {
    expect(timelineBounds(calendarPeriod("2026-12-28", "day"), hours, [])).toEqual({ min: 480, max: 1260, opening: 540 });
    expect(timelineBounds(calendarPeriod("2026-12-27", "day"), hours, [])).toEqual({ min: 480, max: 1260, opening: 540 });
    expect(timelineBounds(calendarPeriod("2027-01-01", "week"), hours, [])).toEqual({ min: 480, max: 1260, opening: 540 });
  });

  it("expands for cross-midnight service or buffer without rounding the event", () => {
    const visitBefore = { ...visit, start: "2026-12-27T23:40:00", end: "2026-12-27T23:55:00", blockedUntil: "2026-12-28T00:05:00" };
    const visitAfter = { ...visit, start: "2026-12-28T23:10:00", end: "2026-12-28T23:55:00", blockedUntil: "2026-12-29T00:05:00" };
    const period = calendarPeriod("2026-12-28", "day");
    expect(timelineBounds(period, hours, [visitBefore, visitAfter])).toEqual({ min: 0, max: 1440, opening: 0 });
    expect(calendarEvents([visit], "day", false)).toMatchObject([
      { start: visit.start, end: visit.end }, { start: visit.end, end: visit.blockedUntil, display: "background" },
    ]);
    expect(calendarEvents([visit], "month", false)).toHaveLength(1);
    expect(monthCounts(period, [visit, visitBefore])).toEqual({ "2026-12-28": 1 });
  });

  it("distinguishes a skipped Warsaw hour from a repeated hour", () => {
    const at = (date) => ({ start: date + "T02:05:00", end: date + "T02:40:00", blockedUntil: date + "T02:50:00" });
    expect(hasSkippedTime(at("2026-03-29"))).toBe(true);
    expect(hasSkippedTime(at("2026-10-25"))).toBe(false);
  });
});
