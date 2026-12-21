import { act, fireEvent, renderHook } from "@testing-library/react";
import { focusManager, onlineManager } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import useAppointmentAvailability from "../useAppointmentAvailability";
import { getAppointmentAvailability } from "../../api/appointmentService";
import { QueryWrapper } from "./wrapper";

vi.mock("../../api/appointmentService",()=>({getAppointmentAvailability:vi.fn()}));
afterEach(()=>{ vi.useRealTimers(); vi.resetAllMocks(); focusManager.setFocused(true); onlineManager.setOnline(true); });

it("waits for both parameters and aborts superseded requests",async()=>{
  getAppointmentAvailability.mockImplementation(()=>new Promise(()=>{}));
  const {rerender,unmount}=renderHook(({id,date})=>useAppointmentAvailability(id,date),{
    wrapper:QueryWrapper,initialProps:{id:"",date:""}});
  expect(getAppointmentAvailability).not.toHaveBeenCalled();
  rerender({id:3,date:"2030-01-15"});
  await vi.waitFor(()=>expect(getAppointmentAvailability).toHaveBeenCalledTimes(1));
  const signal=getAppointmentAvailability.mock.calls[0][2];
  rerender({id:8,date:"2030-01-15"});
  expect(signal.aborted).toBe(true);
  await vi.waitFor(()=>expect(getAppointmentAvailability).toHaveBeenCalledTimes(2));
  unmount();
  expect(getAppointmentAvailability.mock.calls[1][2].aborted).toBe(true);
});

it("polls after a minute, pauses offline, and refreshes on focus and reconnection",async()=>{
  vi.useFakeTimers();
  getAppointmentAvailability.mockResolvedValue({slots:[],closed:false});
  const {result,unmount}=renderHook(()=>useAppointmentAvailability(3,"2030-01-15"),{wrapper:QueryWrapper});
  await vi.waitFor(()=>expect(result.current.isSuccess).toBe(true));
  const before=getAppointmentAvailability.mock.calls.length;
  await act(async()=>{ await vi.advanceTimersByTimeAsync(60_000); });
  expect(getAppointmentAvailability.mock.calls.length).toBeGreaterThan(before);
  act(()=>onlineManager.setOnline(false));
  const calls=getAppointmentAvailability.mock.calls.length;
  await act(async()=>{ await vi.advanceTimersByTimeAsync(60_000); });
  expect(getAppointmentAvailability).toHaveBeenCalledTimes(calls);
  expect(result.current.isOnline).toBe(false);
  act(()=>onlineManager.setOnline(true));
  await vi.waitFor(()=>expect(getAppointmentAvailability.mock.calls.length).toBeGreaterThan(calls));
  const after=getAppointmentAvailability.mock.calls.length;
  act(()=>focusManager.setFocused(false));
  act(()=>focusManager.setFocused(true));
  await vi.waitFor(()=>expect(getAppointmentAvailability.mock.calls.length).toBeGreaterThan(after));
  const focused=getAppointmentAvailability.mock.calls.length;
  act(()=>fireEvent(window,new Event("focus")));
  await vi.waitFor(()=>expect(getAppointmentAvailability.mock.calls.length).toBeGreaterThan(focused));
  unmount();
});
