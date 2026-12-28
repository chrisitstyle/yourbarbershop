import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { QueryClient, QueryObserver, onlineManager } from "@tanstack/react-query";
import { readCalendarStream, openCalendarStream } from "../../api/appointmentCalendarStream";
import { calendarSync, affectedCalendarKey } from "../calendarSync";
import { subscribeCalendar } from "../useAppointmentCalendarLiveUpdates";

vi.mock("../../api/appointmentCalendarStream", async importOriginal => ({
  ...await importOriginal(), openCalendarStream: vi.fn(),
}));

const prefix = "adminAppointmentCalendar";
const range = [prefix, 1, "ADMIN", "2027-01-04", "2027-01-05", 4];
const id = "order:1";
const change = {
  appointmentId: id, version: 3, change: "RESCHEDULED",
  previous: { start: "2027-01-03T23:40:00", blockedUntil: "2027-01-04T00:05:00" },
  current: { start: "2027-01-06T09:00:00", blockedUntil: "2027-01-06T10:00:00" },
};

let client, sync, stop;
beforeEach(() => {
  vi.clearAllMocks();
  vi.useFakeTimers();
  client = new QueryClient();
  sync = calendarSync(client);
});
afterEach(() => {
  stop?.();
  sync.pause();
  client.clear();
  onlineManager.setOnline(true);
  vi.restoreAllMocks();
  vi.useRealTimers();
});

it("decodes split characters and multiline CRLF frames", async () => {
  const message = vi.fn();
  const bytes = new TextEncoder().encode(": keepalive\r\n\r\nid: 9\r\nevent: test\r\ndata: ą\r\ndata: b\r\n\r\n");
  await readCalendarStream(new ReadableStream({
    start(controller) {
      for (const byte of bytes) controller.enqueue(new Uint8Array([byte]));
      controller.close();
    },
  }), message);
  expect(message.mock.calls).toEqual([["test", "9", "ą\nb"]]);
});

it("intersects both half-open ranges, including old buffer and filtered-out visits", () => {
  expect(affectedCalendarKey(range, change)).toBe(true);
  expect(affectedCalendarKey(range, { ...change, previous: { ...change.previous, blockedUntil: "2027-01-04T00:00:00" } })).toBe(false);
  expect(affectedCalendarKey([prefix, "move", 1, "guest-order:1", 1, "2027-01-06"], change)).toBe(true);
  expect(affectedCalendarKey([prefix, "creationAvailability", 1, "2027-01-06", 4], change)).toBe(true);
  expect(affectedCalendarKey([prefix, "details", 1, "ADMIN", "guest-order:1"], change)).toBe(false);
  expect(affectedCalendarKey([prefix, "details", 1, "ADMIN", id], change)).toBe(true);
});

it("rejects a late response and coalesces duplicates without dropping payment or older range changes", async () => {
  let late;
  const read = vi.fn().mockImplementationOnce(() => new Promise(resolve => { late = resolve; })).mockResolvedValue("fresh");
  stop = new QueryObserver(client, { queryKey: range, queryFn: read }).subscribe(() => {});
  sync.message("1", change);
  sync.message("2", { ...change, version: 2 });
  await vi.advanceTimersByTimeAsync(201);
  late("obsolete");
  await vi.advanceTimersByTimeAsync(1);
  expect(client.getQueryData(range)).toBe("fresh");
  sync.message("1", change);
  await vi.advanceTimersByTimeAsync(201);
  expect(read).toHaveBeenCalledTimes(2);
  sync.message("3", { ...change, change: "PAYMENT_CHANGED" });
  await vi.advanceTimersByTimeAsync(201);
  expect(read).toHaveBeenCalledTimes(3);
});

it("defers reads through a drag and suppresses only a matching own mutation", async () => {
  const read = vi.fn().mockResolvedValue([]);
  stop = new QueryObserver(client, { queryKey: range, queryFn: read }).subscribe(() => {});
  await vi.advanceTimersByTimeAsync(1);
  sync.saved({ id, version: 3, start: change.current.start }, true);
  sync.message("1", change);
  await vi.advanceTimersByTimeAsync(250);
  sync.drag(true);
  sync.message("2", { ...change, version: 4 });
  await vi.advanceTimersByTimeAsync(500);
  expect(read).toHaveBeenCalledTimes(1);
  sync.drag(false);
  await vi.advanceTimersByTimeAsync(1);
  expect(read).toHaveBeenCalledTimes(2);
});

it("polls only when visible after 204 and never reconnects in forced mode", async () => {
  const hidden = vi.spyOn(document, "hidden", "get").mockReturnValue(false);
  openCalendarStream.mockResolvedValue(null);
  const refresh = vi.spyOn(sync, "resync");
  const status = vi.fn();
  stop = subscribeCalendar(sync, status, vi.fn());
  await vi.advanceTimersByTimeAsync(60001);
  expect(status).toHaveBeenLastCalledWith("polling");
  expect(refresh).toHaveBeenCalledTimes(2);
  hidden.mockReturnValue(true);
  document.dispatchEvent(new Event("visibilitychange"));
  await vi.advanceTimersByTimeAsync(300000);
  expect(refresh).toHaveBeenCalledTimes(2);
  hidden.mockReturnValue(false);
  document.dispatchEvent(new Event("visibilitychange"));
  expect(refresh).toHaveBeenCalledTimes(3);
  expect(openCalendarStream).toHaveBeenCalledTimes(1);
});

it("reconciles delayed ready, runs the five minute check and aborts on offline", async () => {
  let push;
  openCalendarStream.mockImplementation(signal => new ReadableStream({
    start(controller) {
      push = type => controller.enqueue(new TextEncoder().encode("event:" + type + "\ndata:\n\n"));
      signal.addEventListener("abort", () => controller.close());
    },
  }));
  const refresh = vi.spyOn(sync, "resync");
  const status = vi.fn();
  stop = subscribeCalendar(sync, status, vi.fn());
  await vi.advanceTimersByTimeAsync(2001);
  expect(status).toHaveBeenLastCalledWith("polling");
  push("ready");
  await vi.advanceTimersByTimeAsync(1);
  expect(status).toHaveBeenLastCalledWith("live");
  for (let i = 0; i < 10; i++) {
    push("heartbeat");
    await vi.advanceTimersByTimeAsync(30000);
  }
  expect(refresh).toHaveBeenCalledTimes(3);
  onlineManager.setOnline(false);
  await vi.advanceTimersByTimeAsync(300001);
  expect(refresh).toHaveBeenCalledTimes(3);
  expect(openCalendarStream.mock.calls[0][0].aborted).toBe(true);
});

it("backs off, enters fallback and stops completely on denied access", async () => {
  openCalendarStream.mockRejectedValue(new Error("down"));
  const denied = vi.fn(), status = vi.fn();
  stop = subscribeCalendar(sync, status, denied);
  await vi.advanceTimersByTimeAsync(4000);
  expect(status).toHaveBeenLastCalledWith("polling");
  openCalendarStream.mockRejectedValue({ status: 403 });
  await vi.advanceTimersByTimeAsync(600000);
  expect(denied).toHaveBeenCalledTimes(1);
  expect(openCalendarStream).toHaveBeenCalledTimes(4);
});
