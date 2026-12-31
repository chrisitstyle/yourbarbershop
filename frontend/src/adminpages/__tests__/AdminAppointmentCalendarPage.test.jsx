import { focusManager, QueryClient, QueryClientProvider, QueryObserver } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createInstance } from "i18next";
import pl from "../../api/locales/pl.json";
import en from "../../api/locales/en.json";
import { vi } from "vitest";
import { appointmentCalendarOptions } from "../../hooks/appointmentCalendarQueries";
import { MemoryRouter, useLocation, useNavigate } from "react-router-dom";
import AdminAppointmentCalendarPage from "../AdminAppointmentCalendarPage";
import { VisitContent } from "../CalendarAppointmentPresentation";
import { getAppointmentCalendar, getAppointmentDetails } from "../../api/appointmentCalendarService";
import { createAdminAppointment, getAdminAppointmentAvailability } from "../../api/adminAppointmentCreationService";

vi.mock("../../api/adminAppointmentCreationService", () => ({
  createAdminAppointment: vi.fn(),
  getAdminAppointmentAvailability: vi.fn(),
  appointmentAccessDenied: (error) => [401, 403].includes(error?.status),
}));
vi.mock("../../hooks/useOffers", () => ({
  default: () => ({ offers: [{ idOffer: 1, kind: "Haircut", cost: 85, durationMinutes: 35, bufferMinutes: 10 }] }),
}));

vi.mock("../../api/appointmentCalendarService", () => ({ getAppointmentCalendar: vi.fn(), getAppointmentDetails: vi.fn() }));
vi.mock("../../auth/AuthContextValue", () => ({ useAuth: () => ({ user: { id: 1, role: "ADMIN" } }) }));
const translations = createInstance();
await translations.init({ lng: "en", resources: { en: { translation: en }, pl: { translation: pl } } });

vi.mock("react-i18next", () => ({
  useTranslation: () => ({ i18n: translations, t: (key, values) =>
    ["admin.appointmentCreation.created", "admin.appointmentCreation.buffer"].includes(key)
      ? translations.t(key, values) : key.split(".").at(-1) }),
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
  vi.stubGlobal("matchMedia", () => ({ matches: false, addListener() {}, removeListener() {} }));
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

const visit = {
  id: "guest-order:1",
  customerDisplayName: "Jan K.",
  serviceName: "Precision haircut and beard styling",
  start: "2026-12-28T09:00:00",
  end: "2026-12-28T09:15:00",
  blockedUntil: "2026-12-28T09:25:00",
  appointmentStatus: "NOWE",
};

it("provides an accessible description independently of visually available card space", () => {
  const translate = (key, values) => key.endsWith("bufferUntil") ? "Buffer until " + values.time : "Scheduled";
  render(<VisitContent appointment={visit} month={false} t={translate} />);
  const event = screen.getByRole("img", { name: /09:00.*09:15.*Jan K.*Precision haircut.*Scheduled.*09:25/ });
  expect(event.querySelector(".appointment-calendar-visit-layout")).toHaveAttribute("aria-hidden", "true");
});

it("displays the appointment and its buffer together in time views", async () => {
  getAppointmentCalendar.mockResolvedValue({ ...empty, appointments: [visit] });
  const { container } = start("?view=day&date=2026-12-28");
  expect(await screen.findByRole("img", { name: /Jan K.*NOWE/ })).toBeInTheDocument();
  expect(container.querySelectorAll(".appointment-calendar-buffer")).toHaveLength(1);
  expect(screen.getByText("list").closest("summary")).toHaveAccessibleName(/list count/);
  expect(getAppointmentCalendar).toHaveBeenCalledTimes(1);
});

it("displays the mobile month count once per visit and omits the buffer legend", async () => {
  getAppointmentCalendar.mockResolvedValue({ ...empty, appointments: [visit] });
  const { container } = start("?view=month&date=2026-12-28");
  const badge = await screen.findByLabelText("count");
  expect(badge).toHaveTextContent("1");
  expect(badge.closest('[role="link"]')).toHaveAccessibleName(/^28 1/);
  expect(container.querySelector(".appointment-calendar-buffer-key")).not.toBeInTheDocument();
  expect(container.querySelector(".appointment-calendar-buffer")).not.toBeInTheDocument();
  expect(getAppointmentCalendar).toHaveBeenCalledTimes(1);
});

it("debounces customer search without storing contact data in the location or cache key", async () => {
  const user = userEvent.setup();
  const { client } = start("?view=day&date=2026-12-28");
  await waitFor(() => expect(getAppointmentCalendar).toHaveBeenCalledTimes(1));
  expect(screen.getByRole("button", { name: "filters" })).toHaveAttribute("aria-expanded", "false");
  await user.type(screen.getByRole("searchbox"), "jan@example.com");
  expect(getAppointmentCalendar).toHaveBeenCalledTimes(1);
  await waitFor(() => expect(getAppointmentCalendar).toHaveBeenCalledTimes(2));
  expect(getAppointmentCalendar.mock.lastCall[2]).toEqual({ query: "jan@example.com" });
  expect(screen.getByText("?view=day&date=2026-12-28")).toBeInTheDocument();
  expect(JSON.stringify(client.getQueryCache().getAll().map(({ queryKey }) => queryKey))).not.toContain("jan@example.com");
});

it("loads details only on opening a visit and restores focus on Escape", async () => {
  const user = userEvent.setup();
  getAppointmentCalendar.mockResolvedValue({ ...empty, appointments: [visit] });
  getAppointmentDetails.mockResolvedValue({
    ...visit, customer: { firstName: "Jan", lastName: "Kowal", email: "jan@example.com", phone: "500600700" },
    customerType: "GUEST", bookedPrice: 49, currency: "PLN", durationMinutes: 15, bufferMinutes: 10,
  });
  start("?view=day&date=2026-12-28");
  const trigger = await within(screen.getByRole("region", { name: /December/ })).findByRole("button", { name: /Jan K.*NOWE/ });
  expect(getAppointmentDetails).not.toHaveBeenCalled();
  trigger.focus();
  await user.keyboard("{Enter}");
  const dialog = await screen.findByRole("dialog", { name: "details" });
  expect(await screen.findByRole("link", { name: "jan@example.com" })).toHaveAttribute("href", "mailto:jan@example.com");
  expect(dialog).toHaveTextContent("Jan Kowal");
  expect(getAppointmentDetails).toHaveBeenCalledTimes(1);
  await user.keyboard("{Escape}");
  await waitFor(() => expect(trigger).toHaveFocus());
});

it("shows cancelled visits above the time grid without a buffer", async () => {
  const cancelled = { ...visit, appointmentStatus: "ANULOWANE" };
  getAppointmentCalendar.mockImplementation((_, _signal, filters) =>
    Promise.resolve({ ...empty, appointments: filters.includeCancelled ? [cancelled] : [] }));
  const user = userEvent.setup();
  const { container } = start("?view=week&date=2026-12-28");
  await user.click(screen.getByRole("button", { name: "filters" }));
  await user.click(screen.getByRole("checkbox", { name: "includeCancelled" }));
  expect(await screen.findByText("cancelledRow")).toBeInTheDocument();
  expect(container.querySelector(".appointment-calendar-cancelled-row-event")).toBeInTheDocument();
  expect(container.querySelector(".appointment-calendar-buffer")).not.toBeInTheDocument();
});
it("opens a five-minute visit from the grouped list and cancels its pending details request", async () => {
  const short = { ...visit, end: "2026-12-28T09:05:00", blockedUntil: "2026-12-28T09:05:00" };
  getAppointmentCalendar.mockResolvedValue({ ...empty, appointments: [short] });
  getAppointmentDetails.mockImplementation(() => new Promise(() => {}));
  const user = userEvent.setup();
  start("?view=day&date=2026-12-28");
  const list = (await screen.findByText("list")).closest("details");
  await user.click(list.querySelector("summary"));
  expect(within(list).getByRole("heading", { name: /Monday/ })).toBeVisible();
  const trigger = within(list).getByRole("button", { name: /09:05.*Jan K/ });
  await user.click(trigger);
  expect(await screen.findByText("detailsLoading")).toBeInTheDocument();
  const [id, signal] = getAppointmentDetails.mock.lastCall;
  expect(id).toBe(short.id);
  await user.keyboard("{Escape}");
  await waitFor(() => expect(signal.aborted).toBe(true));
  await waitFor(() => expect(trigger).toHaveFocus());
});
it.each([
  ["pl", "Zarezerwowano wizytę na 5 stycznia 2099 o 09:55.", "Bufor: 10 min (do 10:40)"],
  ["en", "Appointment booked for 5 January 2099 at 09:55.", "Buffer: 10 min (until 10:40)"],
])("keeps a guest draft on refresh, recovers from conflict and confirms booking in %s", async (language, message, buffer) => {
  await translations.changeLanguage(language);
  getAdminAppointmentAvailability.mockResolvedValue({
    slots: [{ time: "09:05", available: true }, { time: "09:55", available: true }],
  });
  const created = { ...visit, start: "2099-01-05T09:55:00" };
  createAdminAppointment.mockRejectedValueOnce({ status: 409, response: { data: { code: "APPOINTMENT_SLOT_TAKEN" } } })
    .mockResolvedValueOnce(created);
  const user = userEvent.setup();
  const { client } = start("?view=day&date=2099-01-05");
  await user.click(screen.getByRole("button", { name: "title" }));
  const dialog = await screen.findByRole("dialog");
  const fields = within(dialog);
  await user.click(fields.getByRole("radio", { name: "GUEST" }));
  await user.type(fields.getByLabelText("firstName"), "Alicja");
  await user.type(fields.getByLabelText("lastName"), "Kowal");
  await user.type(fields.getByLabelText("phone"), "500600700");
  expect(fields.getByRole("checkbox")).toBeDisabled();
  fields.getByRole("combobox", { name: "selectService" }).focus();
  await user.keyboard("{Enter}");
  await user.click(await fields.findByRole("option", { name: /Haircut/ }));
  await fields.findByRole("option", { name: "09:05" });
  await user.selectOptions(fields.getByLabelText("time"), "09:05");
  const guestEmail = fields.getByLabelText("emailOptional");
  await user.click(guestEmail);
  const oversized = "a".repeat(255) + "@example.com";
  await user.paste(oversized);
  expect(guestEmail).toHaveValue(oversized);
  expect(guestEmail).toHaveAccessibleName("emailOptional");
  expect(guestEmail).toHaveAccessibleDescription("emailTooLong");
  expect(fields.getByRole("button", { name: "title" })).toBeDisabled();
  expect(createAdminAppointment).not.toHaveBeenCalled();
  await user.clear(guestEmail);
  expect(guestEmail).not.toHaveAttribute("aria-describedby");
  await client.refetchQueries({ queryKey: ["adminAppointmentCalendar", 1, "ADMIN"] });
  expect(fields.getByLabelText("firstName")).toHaveValue("Alicja");
  await user.click(fields.getByRole("button", { name: "title" }));
  expect(await fields.findByRole("alert")).toHaveTextContent("slotTaken");
  expect(fields.getByLabelText("phone")).toHaveValue("500600700");
  expect(createAdminAppointment.mock.calls[0][0]).toMatchObject({
    sendConfirmation: false, customer: { type: "GUEST", email: null }, start: "2099-01-05T09:05:00",
  });
  await waitFor(() => expect(fields.getByRole("button", { name: "title" })).toBeEnabled());
  await user.selectOptions(fields.getByLabelText("time"), "09:55");
  expect(dialog.querySelector(".booking-summary")).toHaveTextContent(buffer);
  getAppointmentCalendar.mockResolvedValue({ ...empty, appointments: [created] });
  await user.click(fields.getByRole("button", { name: "title" }));
  await waitFor(() => expect(dialog).not.toBeVisible());
  expect(await screen.findByText(message)).toBeVisible();
  expect(createAdminAppointment.mock.calls[1][1]).not.toBe(createAdminAppointment.mock.calls[0][1]);
  await waitFor(() => expect(document.querySelector(".appointment-calendar-event.appointment-calendar-created")).toBeInTheDocument());
});
it("checks trimmed guest contact lengths and replays the original booking after a lost response", async () => {
  getAdminAppointmentAvailability.mockResolvedValue({ slots: [{ time: "09:05", available: true }] });
  createAdminAppointment.mockRejectedValueOnce(new Error("Lost response")).mockResolvedValueOnce(visit);
  const user = userEvent.setup();
  start("?view=day&date=2099-01-05");
  await user.click(screen.getByRole("button", { name: "title" }));
  const fields = within(await screen.findByRole("dialog"));
  await user.click(fields.getByRole("radio", { name: "GUEST" }));

  const firstName = "ą".repeat(44) + "😀";
  const firstNameField = fields.getByLabelText("firstName");
  await user.click(firstNameField);
  await user.paste(` ${firstName} `);
  expect(firstNameField).toHaveValue(` ${firstName} `);
  await user.type(fields.getByLabelText("lastName"), "Kowal");
  await user.type(fields.getByLabelText("phone"), "500600700");
  fields.getByRole("combobox", { name: "selectService" }).focus();
  await user.keyboard("{Enter}");
  await user.click(await fields.findByRole("option", { name: /Haircut/ }));
  await fields.findByRole("option", { name: "09:05" });
  await user.selectOptions(fields.getByLabelText("time"), "09:05");
  await user.click(fields.getByRole("button", { name: "title" }));

  expect(await fields.findByRole("alert")).toHaveTextContent("uncertain");
  expect(firstNameField).toBeDisabled();
  expect(createAdminAppointment.mock.calls[0][0].customer).toMatchObject({ firstName, email: null });
  await user.click(fields.getByRole("button", { name: "retry" }));
  expect(createAdminAppointment).toHaveBeenCalledTimes(2);
  expect(createAdminAppointment.mock.calls[1]).toEqual(createAdminAppointment.mock.calls[0]);
});
