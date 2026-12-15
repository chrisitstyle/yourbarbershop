import { afterEach, expect, it, vi } from "vitest";
import { formatSelectedDateTime, formatShortDate, getCurrentDateTime } from "./dataParser";

afterEach(() => vi.useRealTimers());

if (process.env.EXPECTED_TZ) {
  it("runs in the requested process time zone", () => {
    expect(Intl.DateTimeFormat().resolvedOptions().timeZone).toBe(process.env.EXPECTED_TZ);
  });
}

it.each([
  ["2026-03-08T01:30:00Z", "2026-03-08T02:30:00"],
  ["2026-03-29T00:59:59Z", "2026-03-29T01:59:59"],
  ["2026-03-29T01:00:00Z", "2026-03-29T03:00:00"],
  ["2026-10-25T00:59:59Z", "2026-10-25T02:59:59"],
  ["2026-10-25T01:00:00Z", "2026-10-25T02:00:00"],
  ["2026-11-01T01:30:00Z", "2026-11-01T02:30:00"],
])("reads the Warsaw clock at %s", (instant, expected) => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date(instant));
  expect(getCurrentDateTime()).toBe(expected);
});

it.each(["2026-03-08", "2026-03-29", "2026-10-25"])("preserves wall time on %s", (day) => {
  expect(formatShortDate(day + "T02:30:00.123456")).toContain("02:30");
  expect(formatShortDate(day + "T02:30:00", "en-US")).toMatch(/02:30\s*AM/);
  expect(formatSelectedDateTime(day, 15, 0)).toBe(day + "T15:00:00");
});

it("distinguishes calendar days and instants near midnight", () => {
  expect(formatShortDate("2026-12-20")).toBe(formatShortDate("2026-12-20T00:00:00"));
  expect(formatShortDate("2026-12-19T23:00:00Z")).toBe(formatShortDate("2026-12-20T00:00:00"));
});
