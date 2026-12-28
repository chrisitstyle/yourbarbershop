import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { vi } from "vitest";
import CalendarReschedule from "../CalendarReschedule";
import { moveTimes } from "../utils/appointmentCalendar";
import { dropStart } from "../useAppointmentDrag";
import { moveAvailability, reschedule } from "../../api/appointmentRescheduleService";

vi.mock("../../api/appointmentRescheduleService", () => ({ moveAvailability: vi.fn(), reschedule: vi.fn() }));
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: key => key.split(".").at(-1) }) }));

const visit = { id: "guest-order:9", version: 3, start: "2027-01-04T10:00:00", end: "2027-01-04T10:35:00",
  customer: { firstName: "Jan" }, bufferMinutes: 10, canReschedule: true };
const target = "2027-01-04T10:05:00";
function setup() {
  const client = new QueryClient();
  const success = vi.fn();
  const ui = current => <QueryClientProvider client={client}>
    <CalendarReschedule initial={visit} current={current} online today="2027-01-01" locale="en"
      onBusy={vi.fn()} onSuccess={success} refresh={vi.fn()} />
  </QueryClientProvider>;
  moveAvailability.mockResolvedValue({ starts: [target], version: 3, nearest: target });
  const result = render(ui(visit));
  return { user: userEvent.setup(), success, update: current => result.rerender(ui(current)) };
}

it("retains the selected time but blocks a stale confirmation after polling", async () => {
  const { user, update } = setup();
  await screen.findByRole("option", { name: "10:05" });
  await user.selectOptions(screen.getByRole("combobox"), "10:05");
  expect(screen.getByRole("checkbox")).toBeDisabled();
  expect(screen.getByText("10:05–10:40")).toBeVisible();
  update({ ...visit, version: 4 });
  expect(screen.getByRole("combobox")).toHaveValue("10:05");
  expect(screen.getByRole("alert")).toHaveTextContent("stale");
  expect(screen.getByRole("button", { name: "title" })).toBeDisabled();
});

it("replays the exact request after a lost response despite a newer version", async () => {
  const { user, update, success } = setup();
  reschedule.mockRejectedValueOnce(new Error()).mockResolvedValueOnce({ start: target });
  await user.click(screen.getByRole("button", { name: "nearest" }));
  await waitFor(() => expect(screen.getByRole("combobox")).toHaveValue("10:05"));
  await user.click(screen.getByRole("button", { name: "title" }));
  update({ ...visit, version: 4 });
  await user.click(await screen.findByRole("button", { name: "retry" }));
  expect(reschedule.mock.calls[0]).toEqual(reschedule.mock.calls[1]);
  expect(reschedule.mock.calls[0][1]).toEqual({ newStart: target, expectedVersion: 3, sendNotification: false });
  expect(success).toHaveBeenCalledOnce();
});

it.each([["2027-03-29T08:05:00Z", "10:05"], ["2027-11-01T08:05:00Z", "09:05"]])(
  "uses Warsaw wall time and retains month hours for %s", (instant, expected) => {
    expect(dropStart("week", new Date(instant), visit).slice(11, 16)).toBe(expected);
    expect(dropStart("month", new Date(instant), visit)).toBe(instant.slice(0, 10) + "T10:00:00");
    expect(moveTimes(visit, target)).toEqual({ end: "10:40", until: "10:50" });
  });

it("retains the draft after a slot conflict and submits a different time under a fresh key", async () => {
  const { user, success } = setup();
  const next = "2027-01-04T11:10:00";
  reschedule.mockClear().mockRejectedValueOnce({ status: 409, response: { data: { code: "APPOINTMENT_SLOT_TAKEN" } } })
    .mockResolvedValueOnce({ start: next });
  await screen.findByRole("option", { name: "10:05" });
  await user.selectOptions(screen.getByRole("combobox"), "10:05");
  moveAvailability.mockResolvedValue({ starts: [next], version: 3 });
  await user.click(screen.getByRole("button", { name: "title" }));
  expect(await screen.findByRole("alert")).toHaveTextContent("taken");
  expect(screen.getByText("10:05–10:40")).toBeVisible();
  expect(screen.getByRole("button", { name: "title" })).toBeDisabled();
  await screen.findByRole("option", { name: "11:10" });
  await user.selectOptions(screen.getByRole("combobox"), "11:10");
  await user.click(screen.getByRole("button", { name: "title" }));
  expect(reschedule.mock.calls[0][2]).not.toBe(reschedule.mock.calls[1][2]);
  expect(success).toHaveBeenCalledWith({ start: next });
});

it("requires a fresh review when the dropped visit changed before details arrived", async () => {
  const client = new QueryClient();
  moveAvailability.mockResolvedValue({ starts: [target], version: 3 });
  render(<QueryClientProvider client={client}>
    <CalendarReschedule initial={visit} current={visit} online today="2027-01-01" locale="pl"
      proposed={target} expectedVersion={2} />
  </QueryClientProvider>);
  expect(await screen.findByRole("alert")).toHaveTextContent("stale");
  expect(screen.getByRole("button", { name: "title" })).toBeDisabled();
});
