import { focusManager, QueryClient, QueryClientProvider, QueryObserver } from "@tanstack/react-query";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { vi } from "vitest";
import { appointmentCalendarOptions } from "../../hooks/appointmentCalendarQueries";
import { MemoryRouter, useLocation, useNavigate } from "react-router-dom";
import AdminAppointmentCalendarPage from "../AdminAppointmentCalendarPage";
import { getAppointmentCalendar } from "../../api/appointmentCalendarService";

vi.mock("../../api/appointmentCalendarService", () => ({ getAppointmentCalendar: vi.fn() }));
vi.mock("../../auth/AuthContextValue", () => ({ useAuth: () => ({ user: { id: 1, role: "ADMIN" } }) }));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ i18n: { resolvedLanguage: "en" }, t: (key) => key.split(".").at(-1) }),
}));

const empty = { timeZone: "Europe/Warsaw", openingHours: {}, appointments: [] };

function LocationControls() {
  const location = useLocation();
  const navigate = useNavigate();
  return <><output>{location.search}</output>
    <button onClick={() => navigate(-1)}>Back</button>
    <button onClick={() => navigate(1)}>Forward</button>
  </>;
}

function start(search) {
  const client = new QueryClient();
  return { client, ...render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={["/adminpanel/calendar" + search]}>
        <AdminAppointmentCalendarPage />
        <LocationControls />
      </MemoryRouter>
    </QueryClientProvider>,
  ) };
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.stubGlobal("ResizeObserver", class { observe() {} disconnect() {} });
  getAppointmentCalendar.mockResolvedValue(empty);
});

afterEach(() => vi.unstubAllGlobals());

it("requests one range for a deep link and preserves dates with back and forward", async () => {
  const user = userEvent.setup();
  start("?view=week&date=2027-01-02");
  await waitFor(() => expect(getAppointmentCalendar).toHaveBeenCalledTimes(1));
  expect(getAppointmentCalendar.mock.calls[0][0]).toMatchObject({ from: "2026-12-28", to: "2027-01-04" });
  await user.click(screen.getByRole("button", { name: "month" }));
  expect(screen.getByText("?view=month&date=2027-01-02")).toBeInTheDocument();
  await waitFor(() => expect(getAppointmentCalendar).toHaveBeenCalledTimes(2));
  await user.click(screen.getByRole("button", { name: "Back" }));
  expect(screen.getByText("?view=week&date=2027-01-02")).toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: "Forward" }));
  expect(screen.getByText("?view=month&date=2027-01-02")).toBeInTheDocument();
  expect(getAppointmentCalendar).toHaveBeenCalledTimes(2);
});

it("clears every cached range and suppresses further requests on loss of access", async () => {
  getAppointmentCalendar.mockRejectedValue({ status: 403 });
  const { client } = start("?view=day&date=2026-12-28");
  client.setQueryData(["adminAppointmentCalendar", 1, "ADMIN", "2026-12-20", "2026-12-21"], empty);
  expect(await screen.findByText("forbidden")).toBeInTheDocument();
  await waitFor(() => expect(client.getQueriesData({ queryKey: ["adminAppointmentCalendar"] })).toHaveLength(0));
  expect(screen.getByRole("button", { name: "refresh" })).toHaveAttribute("aria-disabled", "true");
  expect(getAppointmentCalendar).toHaveBeenCalledTimes(1);
});

it("polls only the active range in a focused tab and stops when the observer leaves", async () => {
  vi.useFakeTimers();
  const client = new QueryClient();
  const user = { id: 1, role: "ADMIN" };
  const range = { from: "2026-12-28", to: "2026-12-29" };
  const oldRange = { from: "2026-12-27", to: "2026-12-28" };
  client.setQueryData(appointmentCalendarOptions(user, oldRange).queryKey, empty);
  const observer = new QueryObserver(client, appointmentCalendarOptions(user, range));
  const stop = observer.subscribe(() => {});
  try {
    focusManager.setFocused(true);
    await vi.advanceTimersByTimeAsync(0);
    expect(getAppointmentCalendar).toHaveBeenCalledTimes(1);
    focusManager.setFocused(false);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(getAppointmentCalendar).toHaveBeenCalledTimes(1);
    focusManager.setFocused(true);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(getAppointmentCalendar).toHaveBeenCalledTimes(2);
    expect(getAppointmentCalendar.mock.calls.map(([requested]) => requested)).toEqual([range, range]);
    stop();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(getAppointmentCalendar).toHaveBeenCalledTimes(2);
  } finally {
    stop();
    client.clear();
    focusManager.setFocused(undefined);
    vi.useRealTimers();
  }
});
