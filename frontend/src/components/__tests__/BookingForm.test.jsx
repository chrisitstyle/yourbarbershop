import { QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { MemoryRouter } from "react-router-dom";
import { toast } from "sonner";
import { afterEach, describe, expect, it, vi } from "vitest";
import { API_BASE_URL } from "../../api/config";
import { apiRequest } from "../../api/httpClient";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import { getAppointmentAvailability, getMonthlyAppointmentAvailability } from "../../api/appointmentService";
import { getCheckoutHold } from "../../api/paymentService";
import { getOffers } from "../../api/offerService";
import { AuthContext } from "../../auth/AuthContextValue";
import { createTestQueryClient } from "../../hooks/__tests__/wrapper";
import RegisterOrderLoggedForm from "../RegisterOrderLoggedForm";
import RegisterOrderWithoutAccForm from "../RegisterOrderWithoutAccForm";

vi.mock("../../api/httpClient", () => ({ apiRequest: vi.fn() }));
vi.mock("../../api/appointmentService", () => ({ getAppointmentAvailability: vi.fn(), getMonthlyAppointmentAvailability: vi.fn() }));
vi.mock("../../api/offerService", () => ({ getOffers: vi.fn() }));
vi.mock("../../api/paymentService", () => ({ getCheckoutHold: vi.fn(async () => ({ seconds: 75, serverTime: new Date().toISOString() })) }));
vi.mock("sonner", () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

const offers = [
  { idOffer: 3, kind: "A", cost: 50, durationMinutes: 35, bufferMinutes: 10 },
  { idOffer: 8, kind: "B", cost: 89.99, durationMinutes: 60, bufferMinutes: 15 },
];
function openServices(trigger) {
  trigger.focus();
  fireEvent.keyDown(trigger, { key: "Enter" });
  return screen.findByRole("listbox");
}

async function chooseService(trigger, value) {
  const nativeField = trigger.form.elements.namedItem("idOffer");
  const name = [...nativeField.options].find(option => option.value === value).text;
  const list = await openServices(trigger);
  fireEvent.keyDown(within(list).getByRole("option", {name: label => label.startsWith(name + " ")}), { key: "Enter" });
}

const guest = {
  firstname: "Anna",
  lastname: "Nowak",
  phonenumber: "123456789",
  email: "anna@example.com",
};
const variants = [
  {
    Form: RegisterOrderLoggedForm,
    lng: "pl",
    translation: pl,
    user: { id: 17 },
    endpoint: "/orders",
    keys: [["orders"], ["userDetails", 17]],
  },
  {
    Form: RegisterOrderWithoutAccForm,
    lng: "en",
    translation: en,
    user: null,
    endpoint: "/guestorders",
    keys: [["guestOrders"]],
  },
];

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.resetAllMocks();
  vi.unstubAllGlobals();
});

describe.each(variants)("booking via $endpoint", ({ Form, lng, translation, user, endpoint, keys }) => {
  const { orders, auth } = translation;

  async function setup(offersPromise = Promise.resolve(offers)) {
    if (!vi.isFakeTimers()) {
      vi.useFakeTimers({toFake: ["Date"]});
      vi.setSystemTime(new Date("2099-01-01T10:00:00Z"));
    }
    getMonthlyAppointmentAvailability.mockImplementation(async (offerId, month) => ({offerId, month, days:
      Array.from({length: new Date(Number(month.slice(0,4)), Number(month.slice(5)), 0).getDate()}, (_, i) => ({
        date: `${month}-${String(i+1).padStart(2,"0")}`, status: "AVAILABLE", availableStartCount: 1,
      }))}));
    const client = createTestQueryClient();
    const invalidate = vi.spyOn(client, "invalidateQueries");
    const onSuccess = vi.fn();
    const uuid = vi.spyOn(globalThis.crypto, "randomUUID");
    const i18n = createInstance();
    await i18n.init({ lng, resources: { en: { translation: en }, pl: { translation: pl } } });
    getOffers.mockReturnValue(offersPromise);
    getAppointmentAvailability.mockImplementation(async (offerId, date) => ({offerId,date,closed:false,slots:[{time:"19:30",available:true},{time:"09:00",available:false}]}));
    render(
      <I18nextProvider i18n={i18n}>
        <MemoryRouter>
          <QueryClientProvider client={client}>
            <AuthContext.Provider value={{ user }}>
              <Form onSuccess={onSuccess} />
            </AuthContext.Provider>
          </QueryClientProvider>
        </MemoryRouter>
      </I18nextProvider>,
    );
    return { client, i18n, invalidate, onSuccess, uuid, actor: userEvent.setup() };
  }

  async function selectDay(value) {
    await waitFor(() => expect(document.querySelector(`[data-day="${value}"] button`)).toBeEnabled());
    await userEvent.click(document.querySelector(`[data-day="${value}"] button`));
  }

  async function fillForm() {
    const context = await setup();
    const service = await screen.findByLabelText(orders.selectService);
    const payment = screen.getByLabelText(orders.paymentMethod);
    const submit = screen.getByRole("button", { name: orders.registerBtn });
    if (!user) {
      for (const [id, value] of Object.entries(guest)) {
        fireEvent.change(document.getElementById(id), { target: { value } });
      }
    }
    await chooseService(service, "3");
    await selectDay("2099-01-02");
    await context.actor.click(await screen.findByRole("button", {name: /^19:30/}));
    return { ...context, service, payment, submit };
  }

  const summary = () => within(screen.getByRole("region", {name: orders.summary.title}));
  const expectNoSummary = () => expect(screen.queryByRole("region", {name: /podsumowanie wizyty|appointment summary/i})).toBeNull();

  it("shows the full selected service and local details while retaining comparable dropdown options", async () => {
    const longName = "Kompleksowe strzyżenie i stylizacja bardzo długich włosów z konsultacją i pielęgnacją";
    const catalogue = [offers[0], {...offers[1], kind: longName, durationMinutes: 120}];
    const {i18n} = await setup(Promise.resolve(catalogue));
    const service = await screen.findByLabelText(orders.selectService);
    const field = service.closest(".booking-service");
    const selected = () => service.querySelector(".booking-service__value");
    const details = () => field.querySelector(".order-form__service-details");
    expect(service).toBeRequired();
    expect(selected()).toHaveTextContent(orders.selectServicePlaceholder);
    expect(details()).toBeNull();
    const options = within(await openServices(service));
    expect(options.getByRole("option", {name: /^A /})).toHaveAccessibleName("A 50 " + translation.common.currency + " 35 min");
    const cents = lng === "pl" ? "89,99 zł" : "89.99 PLN";
    const longOption = options.getByRole("option", {name: label => label.startsWith(longName + " ")});
    expect(longOption).toHaveAccessibleName(longName + " " + cents + " 120 min");
    fireEvent.keyDown(longOption, {key:"Enter"});
    expect(selected()).toBeVisible();
    expect(selected()).toHaveTextContent(longName);
    expect(details()).toBeVisible();
    expect(details()).toHaveTextContent(cents);
    expect(details()).toHaveTextContent("120 min");
    expect(details()).not.toHaveTextContent("135 min");
    await act(() => i18n.changeLanguage(lng === "pl" ? "en" : "pl"));
    expect(details()).toHaveTextContent(lng === "pl" ? "89.99 PLN" : "89,99 zł");
    expect(new FormData(service.form).getAll("idOffer")).toEqual(["8"]);

    await chooseService(service, "3");
    expect(selected()).toHaveTextContent("A");
    expect(details()).toHaveTextContent("35 min");
    expect(details()).not.toHaveTextContent("120 min");
    expect(getOffers).toHaveBeenCalledTimes(1);
    expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(2);
    expect(getAppointmentAvailability).not.toHaveBeenCalled();
    expect(apiRequest).not.toHaveBeenCalled();
  });

  it("keeps a booked selection while browsing, escaping and selecting the same service", async () => {
    const {service} = await fillForm();
    const counts = () => [getOffers.mock.calls.length, getMonthlyAppointmentAvailability.mock.calls.length,
      getAppointmentAvailability.mock.calls.length, apiRequest.mock.calls.length];
    const before = counts();
    const saved = screen.getByRole("region", {name: orders.summary.title});
    const shortcut = screen.getByRole("region", {name: translation.availability.next.title});
    const list = await openServices(service);
    fireEvent.keyDown(within(list).getByRole("option", {name:/^A /}), {key:"ArrowDown"});
    fireEvent.keyDown(list, {key:"Escape"});
    await waitFor(() => expect(service).toHaveFocus());
    await chooseService(service, "3");
    expect(screen.getByRole("region", {name: orders.summary.title})).toBe(saved);
    expect(screen.getByRole("region", {name: translation.availability.next.title})).toBe(shortcut);
    expect(counts()).toEqual(before);
  });

  it("uses the current appointment, locale and payment without additional requests", async () => {
    const {actor, i18n} = await setup();
    getAppointmentAvailability.mockImplementation(async (offerId, date) => ({offerId, date, closed: false, slots: [
      {time:"09:00", available:true}, {time:"19:30", available:true}, {time:"20:00", available:true},
    ]}));
    expectNoSummary();
    const service = await screen.findByLabelText(orders.selectService);
    await chooseService(service, "3");
    await screen.findByRole("grid");
    expectNoSummary();
    await selectDay("2099-01-02");
    await screen.findByRole("button", {name:/^09:00/});
    expectNoSummary();

    const callCounts = () => [getOffers.mock.calls.length, getMonthlyAppointmentAvailability.mock.calls.length,
      getAppointmentAvailability.mock.calls.length, apiRequest.mock.calls.length];
    const before = callCounts();
    await actor.click(screen.getAllByRole("tab")[1]);
    await actor.click(screen.getByRole("button", {name:/^19:30/}));
    expect(summary().getByText("A", {exact: true})).toBeVisible();
    expect(summary().getByText("19:30").parentElement).toHaveTextContent("19:30–20:05");
    expect(summary().getByText(orders.paymentCash)).toBeVisible();
    expect(summary().getByText(lng === "pl" ? "50 zł" : "PLN 50")).toBeVisible();
    await actor.click(screen.getByRole("button", {name:/^20:00/}));
    expect(summary().getByText("20:00").parentElement).toHaveTextContent("20:00–20:35");
    const payment = screen.getByLabelText(orders.paymentMethod);
    await actor.selectOptions(payment, "KARTA_NA_MIEJSCU");
    expect(summary().getByText(orders.paymentCardOnSite)).toBeVisible();
    expect(callCounts()).toEqual(before);

    const otherLng = lng === "pl" ? "en" : "pl";
    const other = otherLng === "pl" ? pl : en;
    const card = screen.getByRole("region", {name: orders.summary.title});
    await act(() => i18n.changeLanguage(otherLng));
    expect(screen.getByRole("region", {name: other.orders.summary.title})).toBe(card);
    expect(within(card).getByText(other.orders.paymentCardOnSite)).toBeVisible();
    expect(within(card).getByText("20:00").parentElement).toHaveTextContent("20:00–20:35");
    expect(callCounts()).toEqual(before);
    await act(() => i18n.changeLanguage(lng));
    await actor.click(screen.getAllByRole("tab")[0]);
    expectNoSummary();

    await actor.click(screen.getByRole("button", {name:/^09:00/}));
    await selectDay("2099-01-03");
    expectNoSummary();
    await actor.click(await screen.findByRole("button", {name:/^09:00/}));
    expect(summary().getByText(lng === "pl" ? /3 stycznia/ : /January 3/)).toHaveAttribute("datetime", "2099-01-03");
    await actor.click(screen.getByRole("button", {name:translation.availability.nextMonth}));
    expectNoSummary();
    await selectDay("2099-02-02");
    await actor.click(await screen.findByRole("button", {name:/^09:00/}));
    expect(summary().getByText("09:00").parentElement).toHaveTextContent("09:00–09:35");
    await chooseService(service, "8");
    expectNoSummary();
    await selectDay("2099-02-02");
    await actor.click(await screen.findByRole("button", {name:/^09:00/}));
    expect(summary().getByText("B", {exact:true})).toBeVisible();
    expect(summary().getByText("09:00").parentElement).toHaveTextContent("09:00–10:00");
    expect(summary().getByText(lng === "pl" ? "89,99 zł" : "PLN 89.99")).toBeVisible();
    act(() => service.form.reset());
    expectNoSummary();
    expect(apiRequest).not.toHaveBeenCalled();
  }, 15_000);

  it("keeps the summary while refreshing valid slots and removes it when the slot is lost", async () => {
    const {client} = await fillForm();
    const next = Promise.withResolvers();
    getAppointmentAvailability.mockReturnValueOnce(next.promise);
    let refreshing;
    act(() => { refreshing = client.refetchQueries({queryKey:["appointmentAvailability"]}); });
    await waitFor(() => expect(client.isFetching({queryKey:["appointmentAvailability"]})).toBe(1));
    expect(summary().getByText("19:30")).toBeVisible();
    await act(async () => {
      next.resolve({closed:false,slots:[{time:"19:30",available:false}]});
      await refreshing;
    });
    await waitFor(expectNoSummary);
  });

  function shortcut() {
    return within(screen.getByRole("region", {name: translation.availability.next.title}));
  }

  function publishNext(slot, { fail = false } = {}) {
    const standard = getMonthlyAppointmentAvailability.getMockImplementation();
    getMonthlyAppointmentAvailability.mockImplementation(async (id, month, signal, includeNext) => {
      if (includeNext && fail) throw new Error("Expanded availability unavailable");
      const data = await standard(id, month, signal);
      return includeNext
        ? {...data, nextAvailability:{searchedFrom:"2099-01-01",searchedThrough:"2099-03-31",slot}}
        : data;
    });
  }

  it("uses one expanded request, verifies once and opens the correct period and summary", async () => {
    await setup();
    publishNext({date:"2099-02-02",time:"19:30"});
    const service = await screen.findByLabelText(orders.selectService);
    await chooseService(service, "3");
    await shortcut().findByRole("button", {name:translation.availability.next.choose});
    expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(1);
    expect(getMonthlyAppointmentAvailability).toHaveBeenCalledWith(3,"2099-01",expect.any(AbortSignal),true);
    expect(getAppointmentAvailability).not.toHaveBeenCalled();
    const verified = Promise.withResolvers();
    getAppointmentAvailability.mockReturnValueOnce(verified.promise);
    const button = shortcut().getByRole("button");
    fireEvent.click(button);
    fireEvent.click(button);
    await waitFor(() => expect(getAppointmentAvailability).toHaveBeenCalledTimes(1));
    expect(button).toHaveAttribute("aria-disabled","true");
    verified.resolve({offerId:3,date:"2099-02-02",closed:false,slots:[{time:"19:30",available:true},{time:"09:00",available:true}]});
    expect(await screen.findByRole("region",{name:orders.summary.title})).toBeVisible();
    expect(shortcut().getByRole("button",{name:translation.availability.next.selected})).toHaveAttribute("aria-disabled","true");
    expect(screen.getByRole("tab",{name:new RegExp(translation.availability.period.evening)})).toHaveAttribute("aria-selected","true");
    expect(screen.getByRole("button",{name:/^19:30/})).toHaveAttribute("aria-pressed","true");
    expect(getAppointmentAvailability).toHaveBeenCalledTimes(1);
    expect(getMonthlyAppointmentAvailability.mock.calls.map(call=>[call[0],call[1],call[3]])).toEqual([
      [3,"2099-01",true],[3,"2099-02",undefined],
    ]);
    await chooseService(service, "8");
    expectNoSummary();
    await waitFor(()=>expect(getMonthlyAppointmentAvailability).toHaveBeenCalledTimes(4));
    expect(screen.getByRole("grid")).toHaveAccessibleName(lng==="pl"?"luty 2099":"February 2099");
    expect(getMonthlyAppointmentAvailability.mock.calls.slice(2).map(call=>[call[0],call[1],call[3]])).toEqual([
      [8,"2099-01",true],[8,"2099-02",undefined],
    ]);
    expect(apiRequest).not.toHaveBeenCalled();
  });

  it("recognizes the same manually selected slot and updates the proposal after an expired time", async () => {
    const {actor} = await setup();
    publishNext({date:"2099-01-02",time:"19:30"});
    await chooseService(await screen.findByLabelText(orders.selectService), "3");
    await selectDay("2099-01-02");
    await actor.click(await screen.findByRole("button",{name:/^19:30/}));
    expect(shortcut().getByRole("button",{name:translation.availability.next.selected})).toHaveAttribute("aria-disabled","true");
    vi.setSystemTime(new Date("2099-01-02T18:31:00Z"));
    fireEvent(document,new Event("visibilitychange"));
    await waitFor(()=>expect(shortcut().queryByRole("button",{name:translation.availability.next.choose})).toBeNull());
    await waitFor(expectNoSummary);
    expect(apiRequest).not.toHaveBeenCalled();
  });

  it("keeps a manual selection if the proposed slot has become occupied", async () => {
    const {actor} = await setup();
    publishNext({date:"2099-02-02",time:"19:30"});
    await chooseService(await screen.findByLabelText(orders.selectService), "3");
    await selectDay("2099-01-02");
    await actor.click(await screen.findByRole("button",{name:/^19:30/}));
    getAppointmentAvailability.mockResolvedValueOnce({offerId:3,date:"2099-02-02",closed:false,slots:[]});
    publishNext({date:"2099-02-03",time:"19:30"});
    await actor.click(shortcut().getByRole("button",{name:translation.availability.next.choose}));
    expect(await shortcut().findByText(translation.availability.next.lost)).toBeVisible();
    expect(summary().getByText("19:30")).toBeVisible();
    expect(document.querySelector('[data-day="2099-01-02"]')).toHaveAttribute("data-selected","true");
    expect(apiRequest).not.toHaveBeenCalled();
  });

  it("ignores a delayed shortcut response after month navigation", async () => {
    const {actor} = await setup();
    publishNext({date:"2099-02-02",time:"19:30"});
    await chooseService(await screen.findByLabelText(orders.selectService), "3");
    const verify = Promise.withResolvers();
    getAppointmentAvailability.mockReturnValueOnce(verify.promise);
    await actor.click(await shortcut().findByRole("button",{name:translation.availability.next.choose}));
    await actor.click(screen.getByRole("button",{name:translation.availability.nextMonth}));
    await actor.click(screen.getByRole("button",{name:translation.availability.nextMonth}));
    await act(async()=>verify.resolve({offerId:3,date:"2099-02-02",slots:[{time:"19:30",available:true}]}));
    expect(screen.getByRole("grid")).toHaveAccessibleName(lng==="pl"?"marzec 2099":"March 2099");
    expectNoSummary();
  });

  it("falls back to the standard monthly response when the expansion fails", async () => {
    const {actor} = await setup();
    publishNext(null, {fail:true});
    await chooseService(await screen.findByLabelText(orders.selectService), "3");
    expect(await shortcut().findByText(translation.availability.next.error)).toBeVisible();
    await selectDay("2099-01-02");
    await actor.click(await screen.findByRole("button",{name:/^19:30/}));
    expect(summary().getByText("19:30")).toBeVisible();
    expect(getMonthlyAppointmentAvailability.mock.calls.map(call=>call[3])).toEqual([true,undefined]);
    expect(apiRequest).not.toHaveBeenCalled();
  });

  it("can safely retry an uncertain booking after choosing a different shortcut", async () => {
    vi.spyOn(console,"error").mockImplementation(()=>{});
    const {actor, client, submit} = await fillForm();
    publishNext({date:"2099-02-02",time:"19:30"});
    await act(() => client.refetchQueries({queryKey:["appointmentMonthlyAvailability"]}));
    apiRequest.mockRejectedValueOnce(new Error("Lost response")).mockResolvedValueOnce({data:{id:42}});
    await actor.click(submit);
    await waitFor(()=>expect(toast.error).toHaveBeenCalled());
    await actor.click(shortcut().getByRole("button",{name:translation.availability.next.choose}));
    await shortcut().findByRole("button",{name:translation.availability.next.selected});
    expect(document.querySelector('[data-day="2099-02-02"]')).toHaveAttribute("data-selected","true");
    expect(apiRequest).toHaveBeenCalledTimes(1);
    await actor.click(screen.getByRole("button",{name:new RegExp(translation.availability.retryBooking.split(":")[0])}));
    await waitFor(()=>expect(apiRequest).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[1]).toEqual(apiRequest.mock.calls[0]);
    expect(apiRequest.mock.calls[0][1].data.visitDate).toBe("2099-01-02T19:30:00");
  });

  function expectInvalidations(invalidate) {
    expect(invalidate.mock.calls.slice(1)).toEqual(keys.map((queryKey) => [{ queryKey }]));
    expect(invalidate.mock.calls[0][0].predicate({queryKey:["appointmentAvailability",8,"2099-01-02"]})).toBe(true);
    expect(invalidate.mock.calls[0][0].predicate({queryKey:["appointmentMonthlyAvailability",8,"2099-01"]})).toBe(true);
    expect(invalidate.mock.calls[0][0].predicate({queryKey:["appointmentMonthlyAvailability",8,"2098-12","withNext","2098-12-31"]})).toBe(true);
    expect(invalidate.mock.calls[0][0].predicate({queryKey:["appointmentMonthlyAvailability",8,"2098-09","withNext","2098-09-01"]})).toBe(false);
  }

  it("loads offers and validates the required fields before creating a key", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-19T23:15:00Z"));
    const loading = Promise.withResolvers();
    const { actor, uuid } = await setup(loading.promise);
    expect(screen.getByRole("status")).toHaveTextContent(orders.loadingServices);
    expect(screen.queryByRole("button")).toBeNull();
    loading.resolve(offers);
    const service = await screen.findByLabelText(orders.selectService);
    const nativeService = service.form.elements.namedItem("idOffer");
    expect(nativeService).toBeRequired();
    act(() => { expect(nativeService.checkValidity()).toBe(false); });
    expect(service).toHaveAttribute("aria-invalid", "true");
    const list = await openServices(service);
    expect(list).toHaveTextContent("35 min");
    expect(list).not.toHaveTextContent("10 min");
    expect(list).not.toHaveTextContent("45 min");
    fireEvent.keyDown(within(list).getByRole("option",{name:/^A /}), {key:"Escape"});
    expect(screen.queryByRole("grid")).toBeNull();
    expect(screen.getByRole("button", {name: orders.registerBtn})).toBeDisabled();
    await chooseService(service, "3");
    await screen.findByRole("grid");
    expect(document.querySelector('[data-day="2026-12-19"] button')).toBeDisabled();
    vi.setSystemTime(new Date("2026-12-20T23:00:00Z"));
    fireEvent(document, new Event("visibilitychange"));
    await waitFor(() => expect(document.querySelector('[data-day="2026-12-20"] button')).toBeDisabled());
    expect(screen.queryByRole("button", {name:/^19:30/})).toBeNull();
    if (user) {
      expect(screen.queryByLabelText(auth.email)).toBeNull();
    } else {
      expect(screen.getByText(orders.guestReservation)).toBeVisible();
      expect(screen.getByRole("link")).toHaveAttribute("href", "/register");
      for (const label of [auth.firstname, auth.lastname, orders.phoneNumber, auth.email]) {
        expect(screen.getByLabelText(label)).toBeInvalid();
      }
      const email = screen.getByLabelText(auth.email);
      fireEvent.change(email, { target: { value: "invalid" } });
      expect(email).toBeInvalid();
    }
    await actor.click(screen.getByRole("button", { name: orders.registerBtn }));
    expect(apiRequest).not.toHaveBeenCalled();
    expect(uuid).not.toHaveBeenCalled();
  });

  if (!user) {
    it("blocks an oversized guest draft but retries the saved payload and key", async () => {
      const { actor, submit, uuid } = await fillForm();
      const firstName = document.getElementById("firstname");
      await actor.clear(firstName);
      await actor.paste("😀".repeat(46));
      expect(firstName).toHaveValue("😀".repeat(46));
      expect(firstName).toHaveAccessibleDescription("First name exceeds the 45-character limit.");
      expect(submit).toBeDisabled();
      fireEvent.submit(submit.form);
      expect(uuid).not.toHaveBeenCalled();
      expect(apiRequest).not.toHaveBeenCalled();

      fireEvent.change(firstName, { target: { value: "ą".repeat(44) + "😀" } });
      expect(submit).toBeEnabled();
      apiRequest.mockRejectedValueOnce(new Error("Lost response")).mockResolvedValueOnce({ data: {} });
      await actor.click(submit);
      const retry = await screen.findByRole("button", {
        name: new RegExp(translation.availability.retryBooking.split(":")[0]),
      });
      fireEvent.change(firstName, { target: { value: "x".repeat(46) } });
      expect(submit).toBeDisabled();
      await actor.click(retry);
      await waitFor(() => expect(apiRequest).toHaveBeenCalledTimes(2));
      expect(apiRequest.mock.calls[1]).toEqual(apiRequest.mock.calls[0]);
      expect(uuid).toHaveBeenCalledTimes(1);
    });
  }

  it("locks all controls during a cash booking and clears the key on success", async () => {
    const request = Promise.withResolvers();
    apiRequest.mockReturnValueOnce(request.promise).mockResolvedValueOnce({ data: {} });
    const { actor, submit, onSuccess, invalidate, uuid } = await fillForm();
    expect(uuid).not.toHaveBeenCalled();
    await actor.dblClick(submit);
    await waitFor(() => expect(submit).toBeDisabled());
    expect(submit).toHaveTextContent(orders.registeringOrder);
    for (const field of submit.form.elements) expect(field).toBeDisabled();
    expect(apiRequest).toHaveBeenCalledTimes(1);
    expect(uuid).toHaveBeenCalledTimes(1);
    expect(apiRequest).toHaveBeenCalledWith(API_BASE_URL + endpoint, {
      method: "POST",
      ...(user && { credentials: "include" }),
      headers: { "Idempotency-Key": uuid.mock.results[0].value },
      data: {
        ...(!user && guest),
        idOffer: 3,
        visitDate: "2099-01-02T19:30:00",
        paymentMethod: "GOTOWKA",
      },
    });
    const response = { id: 42 };
    request.resolve({ data: response });
    await waitFor(() => expect(onSuccess).toHaveBeenCalledWith(response));
    expect(toast.success).toHaveBeenCalledWith(orders.successMessage);
    expectInvalidations(invalidate);
    await waitFor(() => expect(submit).toBeEnabled());
    await actor.click(submit);
    await waitFor(() => expect(onSuccess).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[1][1].headers).not.toEqual(apiRequest.mock.calls[0][1].headers);
  });

  it("retries the original online request after losing its response and crossing the cutoff", async () => {
    const { actor, payment, submit } = await fillForm();
    await actor.selectOptions(payment, "BLIK_ONLINE");
    apiRequest.mockRejectedValueOnce(new Error("Lost response")).mockResolvedValueOnce({ data: {} });
    await actor.click(submit);
    await waitFor(() => expect(toast.error).toHaveBeenCalled());

    getCheckoutHold.mockResolvedValueOnce({ seconds: 900, serverTime: "2099-01-02T18:16:00Z" });
    fireEvent(document, new Event("visibilitychange"));
    await waitFor(() => expect(payment).toHaveValue(""));
    const retryLabel = new RegExp(translation.availability.retryBooking.split(":")[0]);
    await actor.click(screen.getByRole("button", { name: retryLabel }));

    await waitFor(() => expect(apiRequest).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[0][1].data.paymentMethod).toBe("BLIK_ONLINE");
    expect(apiRequest.mock.calls[1]).toEqual(apiRequest.mock.calls[0]);
  });

  it("keeps the form after an online rejection and requires a new payment choice", async () => {
    const { actor, payment, submit } = await fillForm();
    await actor.selectOptions(payment, "BLIK_ONLINE");
    apiRequest.mockRejectedValueOnce({ response: { status: 400, data: { code: "ONLINE_PAYMENT_UNAVAILABLE" } } });
    await actor.click(submit);

    await waitFor(() => expect(payment).toHaveValue(""));
    expect(submit).toBeDisabled();
    expect(screen.getByText(translation.payment.chooseMethod, { selector: "p" })).toBeVisible();
    expect(summary()).toBeDefined();
    if (!user) {
      for (const [id, value] of Object.entries(guest)) expect(document.getElementById(id)).toHaveValue(value);
    }
    await actor.selectOptions(payment, "KARTA_NA_MIEJSCU");
    apiRequest.mockResolvedValueOnce({ data: {} });
    await actor.click(submit);
    await waitFor(() => expect(apiRequest).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[1][1].headers).not.toEqual(apiRequest.mock.calls[0][1].headers);
  });

  it("offers on-site payment and a retry when the hold cannot be loaded", async () => {
    getCheckoutHold.mockRejectedValueOnce(new Error("offline"));
    const { actor, payment, submit } = await fillForm();
    expect(payment.querySelector('[value="BLIK_ONLINE"]')).toBeDisabled();
    expect(payment.querySelector('[value="KARTA_ONLINE"]')).toBeDisabled();
    expect(submit).toBeEnabled();
    await actor.click(screen.getByRole("button", { name: translation.availability.retry }));
    await waitFor(() => expect(payment.querySelector('[value="BLIK_ONLINE"]')).toBeEnabled());
  });

  it("clears online payment on resume and re-enables it for a later visit", async () => {
    const { actor, payment, submit } = await fillForm();
    await actor.selectOptions(payment, "KARTA_ONLINE");
    getCheckoutHold.mockResolvedValueOnce({ seconds: 1200, serverTime: "2099-01-02T18:11:00Z" });
    fireEvent(document, new Event("visibilitychange"));
    await waitFor(() => expect(payment).toHaveValue(""));
    expect(submit).toBeDisabled();
    expect(payment.querySelector('[value="BLIK_ONLINE"]')).toBeDisabled();
    await selectDay("2099-01-03");
    await actor.click(await screen.findByRole("button", { name: /^19:30/ }));
    expect(payment.querySelector('[value="KARTA_ONLINE"]')).toBeEnabled();
    expect(payment).toHaveValue("");
  });

  it("redirects online bookings without showing the on-site confirmation", async () => {
    const { actor, payment, submit, onSuccess, invalidate } = await fillForm();
    const checkoutUrl = "https://checkout.example.test/session";
    apiRequest.mockResolvedValueOnce({ data: { checkoutUrl } });
    await actor.selectOptions(payment, "BLIK_ONLINE");
    const location = { href: "" };
    vi.stubGlobal("window", { ...window, document, location });
    await actor.click(submit);
    await waitFor(() => expect(location.href).toBe(checkoutUrl));
    expect(apiRequest.mock.calls[0][1].data.paymentMethod).toBe("BLIK_ONLINE");
    expect(apiRequest.mock.calls[0][1].data).toEqual({ ...(!user && guest), idOffer: 3,
      visitDate: "2099-01-02T19:30:00", paymentMethod: "BLIK_ONLINE" });
    expect(summary().getByText(translation.enums.BLIK_ONLINE)).toBeVisible();
    expectInvalidations(invalidate);
    expect(onSuccess).not.toHaveBeenCalled();
    expect(toast.success).not.toHaveBeenCalled();
  });

  it.each([new Error("Timeout"), {response:{status:503,data:"Checkout temporarily unavailable"}}])(
    "retains the idempotency key after an uncertain booking result: %j", async (failure) => {
    vi.spyOn(console,"error").mockImplementation(()=>{});
    const {actor,submit}=await fillForm();
    apiRequest.mockRejectedValueOnce(failure).mockResolvedValueOnce({data:{}});
    await actor.click(submit);
    await waitFor(()=>expect(toast.error).toHaveBeenCalled());
    await actor.click(submit);
    await waitFor(()=>expect(apiRequest).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[0][1].headers).toEqual(apiRequest.mock.calls[1][1].headers);
  });

  it("starts a new business attempt when the date changes",async()=>{
    vi.spyOn(console,"error").mockImplementation(()=>{});
    const {actor,submit}=await fillForm();
    apiRequest.mockRejectedValueOnce(new Error("Timeout")).mockResolvedValueOnce({data:{}});
    await actor.click(submit);
    await waitFor(()=>expect(toast.error).toHaveBeenCalled());
    await selectDay("2099-01-03");
    expect(submit).toBeDisabled();
    await actor.click(await screen.findByRole("button",{name:/^19:30/}));
    await actor.click(submit);
    await waitFor(()=>expect(apiRequest).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[0][1].headers).not.toEqual(apiRequest.mock.calls[1][1].headers);
    expect(apiRequest.mock.calls[1][1].data.visitDate).toBe("2099-01-03T19:30:00");
  });

  it("clears only time on a slot conflict and preserves fields on other conflicts",async()=>{
    vi.spyOn(console,"error").mockImplementation(()=>{});
    const {actor,submit}=await fillForm();
    apiRequest.mockRejectedValueOnce({response:{status:409,data:{code:"OTHER"}}});
    await actor.click(submit);
    await waitFor(()=>expect(toast.error).toHaveBeenCalled());
    expect(screen.getByRole("button",{name:/^19:30/})).toHaveAttribute("aria-pressed","true");
    expect(summary().getByText("19:30")).toBeVisible();
    apiRequest.mockRejectedValueOnce({response:{status:409,data:{code:"APPOINTMENT_SLOT_TAKEN"}}});
    await actor.click(submit);
    await waitFor(()=>expect(screen.getByRole("button",{name:/^19:30/})).toHaveAttribute("aria-pressed","false"));
    expect(document.querySelector('[data-day="2099-01-02"]')).toHaveAttribute("data-selected", "true");
    expectNoSummary();
    expect(submit).toBeDisabled();
  });

  it("blocks a selected time that elapses in Warsaw and rechecks before writing",async()=>{
    vi.useFakeTimers({toFake:["Date"]});
    vi.setSystemTime(new Date("2099-01-02T18:29:00Z"));
    const {submit,actor}=await fillForm();
    vi.setSystemTime(new Date("2099-01-02T18:30:00Z"));
    fireEvent(document,new Event("visibilitychange"));
    await waitFor(() => expect(submit).toBeDisabled());
    expect(screen.queryByRole("button",{name:/^19:30/})).toBeNull();
    expect(apiRequest).not.toHaveBeenCalled();
    vi.setSystemTime(new Date("2099-01-02T17:00:00Z"));
    fireEvent(document,new Event("visibilitychange"));
    await actor.click(await screen.findByRole("button",{name:/^19:30/}));
    getAppointmentAvailability.mockResolvedValue({closed:false,slots:[{time:"19:30",available:false}]});
    await actor.click(submit);
    await waitFor(()=>expect(submit).toBeDisabled());
    expect(apiRequest).not.toHaveBeenCalled();
  });

  it("discards old responses after changing date and blocks unavailable API",async()=>{
    const {actor,submit}=await fillForm();
    const old=Promise.withResolvers();
    getAppointmentAvailability.mockReturnValueOnce(old.promise).mockResolvedValueOnce({closed:true,slots:[]});
    await selectDay("2099-01-03");
    await waitFor(()=>expect(getAppointmentAvailability).toHaveBeenLastCalledWith(3,"2099-01-03",expect.any(AbortSignal)));
    await selectDay("2099-01-04");
    await screen.findByText(translation.availability.closed);
    old.resolve({closed:false,slots:[{time:"12:00",available:true}]});
    expect(screen.queryByRole("button",{name:/12:00/})).toBeNull();
    expect(submit).toBeDisabled();
    getAppointmentAvailability.mockRejectedValue(new Error("offline"));
    await selectDay("2099-01-05");
    await screen.findByText(translation.availability.unavailable);
    expect(submit).toBeDisabled();
    expect(screen.getByRole("button",{name:translation.availability.retry})).toBeEnabled();
    expect(actor).toBeDefined();
  });
  it("retains the original uncertain payload and key across calendar navigation and a changed booking", async () => {
    vi.spyOn(console,"error").mockImplementation(()=>{});
    const {actor, submit} = await fillForm();
    apiRequest.mockRejectedValueOnce(new Error("Lost response"));
    await actor.click(submit);
    await waitFor(() => expect(toast.error).toHaveBeenCalled());
    expect(summary().getByText("19:30")).toBeVisible();
    const original = apiRequest.mock.calls[0];
    await actor.click(screen.getByRole("button", {name: translation.availability.nextMonth}));
    expect(submit).toBeDisabled();
    expectNoSummary();
    await actor.click(screen.getByRole("button", {name: translation.availability.previousMonth}));
    getAppointmentAvailability.mockResolvedValue({closed:false,slots:[{time:"19:30",available:false}]});
    apiRequest.mockResolvedValueOnce({data:{id:42}});
    await actor.click(screen.getByRole("button", {name: new RegExp(translation.availability.retryBooking.split(":")[0])}));
    await waitFor(() => expect(apiRequest).toHaveBeenCalledTimes(2));
    expect(apiRequest.mock.calls[1]).toEqual(original);
    expect(original[1].data.visitDate).toBe("2099-01-02T19:30:00");
  });

  it("clears an elapsed day at Warsaw midnight and preserves the remaining fields",async()=>{
    vi.useFakeTimers({toFake:["Date"]});
    vi.setSystemTime(new Date("2099-01-02T18:29:00Z"));
    const {submit}=await fillForm();
    vi.setSystemTime(new Date("2099-01-02T23:00:00Z"));
    fireEvent(document,new Event("visibilitychange"));
    await waitFor(() => expect(submit).toBeDisabled());
    expect(document.querySelector('[data-day="2099-01-02"]')).not.toHaveAttribute("data-selected");
    expect(document.querySelector('[data-day="2099-01-02"] button')).toBeDisabled();
    expect(screen.queryByRole("button",{name:/^19:30/})).toBeNull();
    expect(screen.getByLabelText(orders.paymentMethod)).toHaveValue("GOTOWKA");
    if (!user) for (const [id,value] of Object.entries(guest)) expect(document.getElementById(id)).toHaveValue(value);
    expect(apiRequest).not.toHaveBeenCalled();
    await waitFor(()=>expect(getMonthlyAppointmentAvailability.mock.calls.length).toBeGreaterThan(1));
  });

});
