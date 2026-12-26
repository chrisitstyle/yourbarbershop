import { useState } from "react";
import { render, screen, act, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import pl from "../../api/locales/pl.json";
import en from "../../api/locales/en.json";
import { getMonthlyAppointmentAvailability } from "../../api/appointmentService";
import { createTestQueryClient } from "../../hooks/__tests__/wrapper";
import BookingDateTimePicker from "../BookingDateTimePicker";

vi.mock("../../api/appointmentService", () => ({ getMonthlyAppointmentAvailability: vi.fn() }));
afterEach(() => vi.resetAllMocks());
const slots = ["09:00", "11:45", "12:00", "15:45", "16:00", "19:15"].map(time => ({time,available:true}));
function summary(month="2030-09") {
  return {month, days: Array.from({length:new Date(Number(month.slice(0,4)),Number(month.slice(5)),0).getDate()},(_,i)=>({date:`${month}-${String(i+1).padStart(2,"0")}`,status:i===0||i===7?"CLOSED":i===2?"FULL":i===3?"LIMITED":"AVAILABLE",availableStartCount:i===0||i===2||i===7?0:6}))};
}
async function setup(lng="en", props={}) {
  const i18n = createInstance();
  await i18n.init({lng,resources:{pl:{translation:pl},en:{translation:en}}});
  const client=createTestQueryClient();
  getMonthlyAppointmentAvailability.mockImplementation(async(id,month)=>summary(month));
  function Harness() {
    const [date,setDate]=useState("");
    const [time,setTime]=useState("");
    const [id,setId]=useState(3);
    return <><button onClick={()=>setId(8)}>service B</button><output aria-label="selection">{date}/{time}</output>
      <BookingDateTimePicker offerId={id} selectedDate={date} selectedTime={time}
        onDateChange={value=>{setDate(value);setTime("");}} onTimeChange={setTime}
        now="2030-09-01T08:00:00" disabled={false} notice="" timeLabel="Times"
        availability={{isOnline:true,isError:false,fetchStatus:"idle",isPending:false,data:{slots,closed:false},refetch:vi.fn()}} {...props}/></>;
  }
  render(<I18nextProvider i18n={i18n}><QueryClientProvider client={client}><Harness/></QueryClientProvider></I18nextProvider>);
  const initialMonth=(props.now ?? "2030-09-01").slice(0,7);
  await waitFor(()=>expect(document.querySelector(`[data-day="${initialMonth}-02"] button`)).toBeEnabled());
  const actor=userEvent.setup();
  async function day(value) {await actor.click(document.querySelector(`[data-day="2030-09-${value}"] button`));}
  return {actor,day,client};
}
it.each(["pl","en"])("renders accessible states and all groups in %s",async lng=>{
  const {actor,day}=await setup(lng);
  expect(document.querySelector('[data-day="2030-09-01"] button')).toBeDisabled();
  expect(document.querySelector('[data-day="2030-09-03"] button')).toBeDisabled();
  expect(document.querySelector('[data-day="2030-09-04"]')).toHaveClass("limited");
  expect(document.querySelector('[data-day="2030-09-02"]')).toHaveClass("abundant");
  expect(document.querySelector('[data-day="2030-09-03"]')).toHaveClass("full");
  expect(document.querySelector('[data-day="2030-09-01"]')).toHaveClass("closed");
  for (const label of lng === "pl"
    ? ["Dużo terminów", "Mało terminów", "Brak terminów", "Zamknięte"]
    : ["Many times available", "Limited availability", "Fully booked", "Closed"]) {
    expect(screen.getByText(label)).toBeVisible();
  }
  await day("02");
  const tabs=screen.getAllByRole("tab");
  expect(tabs).toHaveLength(3);
  expect(tabs[0]).toHaveAttribute("aria-selected","true");
  expect(screen.getAllByRole("button",{name:/^\d{2}:\d{2}/})).toHaveLength(2);
  await actor.click(screen.getByRole("button",{name:/^09:00/}));
  expect(screen.getByLabelText("selection")).toHaveTextContent("2030-09-02/09:00");
  await actor.click(tabs[1]);
  expect(screen.getByLabelText("selection")).toHaveTextContent("2030-09-02/");
  expect(screen.queryByRole("button",{name:/^09:00/})).toBeNull();
  expect(screen.getByRole("button",{name:/^15:45/})).toBeVisible();
  await day("04");
  expect(screen.getAllByRole("tab")[1]).toHaveAttribute("aria-selected","true");
  act(() => screen.getAllByRole("tab")[1].focus());
  await actor.keyboard("{ArrowRight}");
  expect(screen.getAllByRole("tab")[2]).toHaveFocus();
  expect(screen.getAllByRole("tab")[2]).toHaveAttribute("aria-selected","true");
  await actor.keyboard("{Home}");
  expect(screen.getAllByRole("tab")[0]).toHaveFocus();
});
it("omits an unnecessary switch for one nonempty period",async()=>{
  const {day}=await setup("en",{availability:{isOnline:true,fetchStatus:"idle",data:{slots:[slots[4]],closed:false}}});
  await day("02");
  expect(screen.queryByRole("tablist")).toBeNull();
  expect(screen.getByRole("button",{name:/^16:00/})).toBeVisible();
});
it("clears hidden selections when navigating and ignores old monthly responses",async()=>{
  const {actor,day}=await setup();
  await day("02");await actor.click(screen.getByRole("button",{name:/^09:00/}));
  const old=Promise.withResolvers();
  getMonthlyAppointmentAvailability.mockReturnValueOnce(old.promise).mockResolvedValueOnce(summary("2030-11"));
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  expect(screen.getByLabelText("selection")).toHaveTextContent("/");
  const signal=getMonthlyAppointmentAvailability.mock.calls.at(-1)[2];
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  expect(signal.aborted).toBe(true);
  await screen.findByRole("grid",{name:"November 2030"});
  old.resolve(summary("2030-10"));
  expect(screen.queryByRole("grid",{name:"October 2030"})).toBeNull();
});
it("aborts a superseded service request",async()=>{
  const {actor}=await setup();
  getMonthlyAppointmentAvailability.mockImplementation(()=>new Promise(()=>{}));
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  const signal=getMonthlyAppointmentAvailability.mock.calls.at(-1)[2];
  await actor.click(screen.getByRole("button",{name:"service B"}));
  expect(signal.aborted).toBe(true);
  expect(getMonthlyAppointmentAvailability.mock.calls.at(-1)[0]).toBe(8);
});
it("does not present a fetch error as a full month",async()=>{
  const {actor}=await setup();
  getMonthlyAppointmentAvailability.mockRejectedValue(new Error("Network"));
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  expect(await screen.findByText(en.availability.monthError)).toBeVisible();
  expect(screen.queryByText(en.availability.emptyMonth)).toBeNull();
  expect(document.querySelectorAll(".rdp-day.full")).toHaveLength(0);
  expect(screen.getByRole("button",{name:en.availability.retry})).toBeEnabled();
});

it("navigates December to January and renders leap February",async()=>{
  const {actor}=await setup("en",{now:"2031-12-01T08:00:00"});
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  expect(await screen.findByRole("grid",{name:"January 2032"})).toBeVisible();
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  await waitFor(()=>expect(document.querySelector('[data-day="2032-02-29"] button')).toBeEnabled());
  expect(document.querySelector('[data-day="2032-02-30"]')).toBeNull();
});
it("distinguishes a completely full month from a failed fetch",async()=>{
  const {actor}=await setup();
  getMonthlyAppointmentAvailability.mockImplementation(async(id,month)=>({...summary(month),days:summary(month).days.map(day=>({...day,status:"FULL",availableStartCount:0}))}));
  await actor.click(screen.getByRole("button",{name:"Next month"}));
  expect(await screen.findByText(en.availability.emptyMonth)).toBeVisible();
  expect(document.querySelectorAll(".rdp-day.full")).toHaveLength(31);
  expect(screen.queryByText(en.availability.monthError)).toBeNull();
});

it.each([
  ["2038-02", 4],
  ["2030-10", 5],
  ["2030-12", 6],
])("renders only the weeks of %s", async (month, weeks) => {
  await setup("en", {now: month + "-01T08:00:00"});
  expect(screen.getByRole("grid").querySelectorAll(".rdp-week")).toHaveLength(weeks);
  expect(screen.getByRole("grid").querySelector(".rdp-outside button")).toBeNull();
});

it.each(["pl", "en"])("returns to the current salon month with focus in %s", async lng => {
  const {actor} = await setup(lng);
  const messages = (lng === "pl" ? pl : en).availability;
  const next = screen.getByRole("button", {name: messages.nextMonth});
  expect(screen.queryByRole("button", {name: messages.currentMonth})).toBeNull();
  expect(screen.getByRole("button", {name: messages.previousMonth})).toHaveAttribute("aria-disabled", "true");
  await actor.click(next);
  expect(next).toHaveFocus();
  const back = screen.getByRole("button", {name: messages.currentMonth});
  back.focus();
  await actor.keyboard("{Enter}");
  expect(screen.queryByRole("button", {name: messages.currentMonth})).toBeNull();
  expect(next).toHaveFocus();
  expect(screen.getByRole("grid")).toHaveAccessibleName(lng === "pl" ? "wrzesień 2030" : "September 2030");
});

it.each([
  ["pl", 1, "1 godzina do wyboru"],
  ["pl", 2, "2 godziny do wyboru"],
  ["pl", 5, "5 godzin do wyboru"],
  ["pl", 42, "42 godziny do wyboru"],
  ["en", 1, "1 available time"],
  ["en", 5, "5 available times"],
])("localizes the number of times in %s for %i slots", async (lng, count, label) => {
  const dailySlots = Array.from({length: count}, (_, i) => ({
    time: String(9 + Math.floor(i / 4)).padStart(2, "0") + ":" + String(i % 4 * 15).padStart(2, "0"),
    available: true,
  }));
  const {day} = await setup(lng, {availability: {
    isOnline: true, fetchStatus: "idle", data: {slots: dailySlots, closed: false},
  }});
  await day("02");
  expect(screen.getByText(label)).toBeVisible();
});

it("keeps keyboard navigation and selection available across months", async () => {
  const {actor} = await setup("en", {now: "2030-09-02T08:00:00"});
  const button = date => document.querySelector('[data-day="' + date + '"] button');
  expect(button("2030-09-01")).toBeDisabled();
  expect(button("2030-09-01")).toHaveAccessibleName(/Past day/);
  expect(button("2030-09-01").parentElement).not.toHaveClass("closed");
  expect(button("2030-09-02")).toHaveAccessibleName(/Today/);
  button("2030-09-04").focus();
  await actor.keyboard("{ArrowLeft}");
  expect(button("2030-09-02")).toHaveFocus();
  await actor.keyboard("{End}");
  expect(button("2030-09-07")).toHaveFocus();
  await actor.keyboard("{Home}");
  expect(button("2030-09-02")).toHaveFocus();
  await actor.keyboard("{Enter}");
  expect(button("2030-09-02").parentElement).toHaveAttribute("aria-selected", "true");
  await actor.keyboard("{PageDown}");
  await waitFor(() => expect(button("2030-10-02")).toHaveFocus());
  await actor.keyboard("{PageUp}");
  await waitFor(() => expect(button("2030-09-02")).toHaveFocus());
  await actor.keyboard(" ");
  expect(button("2030-09-02").parentElement).toHaveAttribute("aria-selected", "true");
});
