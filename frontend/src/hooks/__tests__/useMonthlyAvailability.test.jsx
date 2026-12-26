import { act, renderHook, waitFor } from "@testing-library/react";
import { QueryClientProvider, onlineManager } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import useMonthlyAvailability from "../useMonthlyAvailability";
import { getMonthlyAppointmentAvailability } from "../../api/appointmentService";
import { createTestQueryClient } from "./wrapper";
vi.mock("../../api/appointmentService",()=>({getMonthlyAppointmentAvailability:vi.fn()}));
afterEach(()=>{vi.useRealTimers();vi.resetAllMocks();onlineManager.setOnline(true);});
function setup(initial={id:"",month:"2030-01",today:"2030-01-01"}) {
  const client=createTestQueryClient();
  const wrapper=({children})=><QueryClientProvider client={client}>{children}</QueryClientProvider>;
  return {...renderHook(({id,month,today})=>useMonthlyAvailability(id,month,today),{wrapper,initialProps:initial}),client};
}
it("uses stable keys and the agreed cache policy without render refetches",async()=>{
  getMonthlyAppointmentAvailability.mockResolvedValue({days:[]});
  const {rerender,client}=setup();
  expect(getMonthlyAppointmentAvailability).not.toHaveBeenCalled();
  rerender({id:3,month:"2030-01",today:"2030-01-01"});
  await waitFor(()=>expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(1));
  rerender({id:3,month:"2030-01",today:"2030-01-01"});
  expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(1);
  const query=client.getQueryCache().find({queryKey:["appointmentMonthlyAvailability",3,"2030-01"]});
  expect(query.options).toMatchObject({staleTime:60000,gcTime:600000,refetchInterval:120000,refetchIntervalInBackground:false});
});
it("aborts a superseded month and service",async()=>{
  getMonthlyAppointmentAvailability.mockImplementation(()=>new Promise(()=>{}));
  const {rerender,unmount}=setup({id:3,month:"2030-01",today:"2030-01-01"});
  await waitFor(()=>expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(1));
  const first=getMonthlyAppointmentAvailability.mock.calls[0][2];
  rerender({id:3,month:"2030-02",today:"2030-01-01"});
  expect(first.aborted).toBe(true);
  const second=getMonthlyAppointmentAvailability.mock.calls[1][2];
  rerender({id:8,month:"2030-02",today:"2030-01-01"});
  expect(second.aborted).toBe(true);
  unmount();
});
it("refreshes at Warsaw midnight without waiting for the cache to become stale",async()=>{
  getMonthlyAppointmentAvailability.mockResolvedValue({days:[]});
  const {rerender}=setup({id:3,month:"2030-01",today:"2030-01-01"});
  await waitFor(()=>expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(1));
  rerender({id:3,month:"2030-01",today:"2030-01-02"});
  await waitFor(()=>expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(2));
});
it("executes the two-minute polling callback and pauses offline",async()=>{
  const interval=vi.spyOn(globalThis,"setInterval");
  getMonthlyAppointmentAvailability.mockResolvedValue({days:[]});
  const {result,unmount}=setup({id:3,month:"2030-01",today:"2030-01-01"});
  await waitFor(()=>expect(result.current.isSuccess).toBe(true));
  const tick=interval.mock.calls.findLast(call=>call[1]===120000)?.[0];
  expect(tick).toBeTypeOf("function");
  expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(1);
  await act(async()=>{tick();});
  await waitFor(()=>expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(2));
  act(()=>onlineManager.setOnline(false));
  await act(async()=>{tick();});
  expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(2);
  unmount();
  interval.mockRestore();
});
