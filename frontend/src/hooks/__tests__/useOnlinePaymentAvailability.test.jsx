import { act, renderHook } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { getCheckoutHold } from "../../api/paymentService";
import useOnlinePaymentAvailability from "../useOnlinePaymentAvailability";
import { QueryWrapper } from "./wrapper";

vi.mock("../../api/paymentService", () => ({ getCheckoutHold: vi.fn() }));

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
  vi.resetAllMocks();
});

it.each([
  ["2026-01-16T13:15:00", "2026-01-16T12:00:01Z", 900, false],
  ["2026-01-16T13:15:00", "2026-01-16T12:00:00Z", 900, true],
  ["2026-01-16T13:15:00", "2026-01-16T11:59:59Z", 900, true],
  ["2026-07-16T14:15:00", "2026-07-16T12:00:00Z", 900, true],
  ["2026-07-16T14:15:00", "2026-07-16T12:00:00Z", 1200, false],
])("uses salon time for %s at %s with a %i s hold", async (visit, serverTime, seconds, allowed) => {
  vi.useFakeTimers();
  vi.spyOn(performance, "now").mockReturnValue(0);
  vi.setSystemTime(new Date("2040-05-01T22:00:00Z"));
  getCheckoutHold.mockResolvedValue({ seconds, serverTime });
  const { result } = renderHook(() => useOnlinePaymentAvailability(visit), { wrapper: QueryWrapper });
  await act(() => vi.advanceTimersByTimeAsync(5));

  expect(result.current.seconds).toBe(seconds);
  expect(result.current.unavailable).toBe(!allowed);
});

it("disables online payment just after the inclusive boundary without polling", async () => {
  vi.useFakeTimers();
  getCheckoutHold.mockResolvedValue({ seconds: 75, serverTime: "2026-01-16T12:13:44Z" });
  const { result } = renderHook(() => useOnlinePaymentAvailability("2026-01-16T13:15:00"), { wrapper: QueryWrapper });

  await act(() => vi.advanceTimersByTimeAsync(1000));
  expect(result.current.canPayOnline()).toBe(true);
  await act(() => vi.advanceTimersByTimeAsync(1));
  expect(result.current.unavailable).toBe(true);
  expect(getCheckoutHold).toHaveBeenCalledTimes(1);
});
