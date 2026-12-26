import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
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
import { getOffers } from "../../api/offerService";
import { AuthContext } from "../../auth/AuthContextValue";
import { createTestQueryClient } from "../../hooks/__tests__/wrapper";
import RegisterOrderLoggedForm from "../RegisterOrderLoggedForm";
import RegisterOrderWithoutAccForm from "../RegisterOrderWithoutAccForm";

vi.mock("../../api/httpClient", () => ({ apiRequest: vi.fn() }));
vi.mock("../../api/appointmentService", () => ({ getAppointmentAvailability: vi.fn(), getMonthlyAppointmentAvailability: vi.fn() }));
vi.mock("../../api/offerService", () => ({ getOffers: vi.fn() }));
vi.mock("../../api/paymentService", () => ({ getCheckoutHold: async () => ({ seconds: 75 }) }));
vi.mock("sonner", () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

const offers = [
  { idOffer: 3, kind: "A", cost: 50, durationMinutes: 35, bufferMinutes: 10 },
  { idOffer: 8, kind: "B", cost: 70 },
];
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
    await i18n.init({ lng, resources: { [lng]: { translation } } });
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
    return { invalidate, onSuccess, uuid, actor: userEvent.setup() };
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
    fireEvent.change(service, { target: { value: "3" } });
    await selectDay("2099-01-02");
    await context.actor.click(await screen.findByRole("button", {name: /^19:30/}));
    return { ...context, service, payment, submit };
  }

  function expectInvalidations(invalidate) {
    expect(invalidate.mock.calls.slice(1)).toEqual(keys.map((queryKey) => [{ queryKey }]));
    expect(invalidate.mock.calls[0][0].predicate({queryKey:["appointmentAvailability",8,"2099-01-02"]})).toBe(true);
    expect(invalidate.mock.calls[0][0].predicate({queryKey:["appointmentMonthlyAvailability",8,"2099-01"]})).toBe(true);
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
    expect(service).toBeInvalid();
    expect(service).toHaveTextContent("35 min");
    expect(service).not.toHaveTextContent("10 min");
    expect(service).not.toHaveTextContent("45 min");
    expect(screen.queryByRole("grid")).toBeNull();
    expect(screen.getByRole("button", {name: orders.registerBtn})).toBeDisabled();
    fireEvent.change(service, {target: {value: "3"}});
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
    apiRequest.mockRejectedValueOnce({response:{status:409,data:{code:"APPOINTMENT_SLOT_TAKEN"}}});
    await actor.click(submit);
    await waitFor(()=>expect(screen.getByRole("button",{name:/^19:30/})).toHaveAttribute("aria-pressed","false"));
    expect(document.querySelector('[data-day="2099-01-02"]')).toHaveAttribute("data-selected", "true");
    expect(submit).toBeDisabled();
  });

  it("blocks a selected time that elapses in Warsaw and rechecks before writing",async()=>{
    vi.useFakeTimers({toFake:["Date"]});
    vi.setSystemTime(new Date("2099-01-02T18:29:00Z"));
    const {submit,actor}=await fillForm();
    vi.setSystemTime(new Date("2099-01-02T18:30:00Z"));
    fireEvent(document,new Event("visibilitychange"));
    expect(submit).toBeDisabled();
    expect(screen.queryByRole("button",{name:/^19:30/})).toBeNull();
    expect(apiRequest).not.toHaveBeenCalled();
    vi.setSystemTime(new Date("2099-01-02T17:00:00Z"));
    fireEvent(document,new Event("visibilitychange"));
    await actor.click(screen.getByRole("button",{name:/^19:30/}));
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
    const original = apiRequest.mock.calls[0];
    await actor.click(screen.getByRole("button", {name: translation.availability.nextMonth}));
    expect(submit).toBeDisabled();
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
    expect(submit).toBeDisabled();
    expect(document.querySelector('[data-day="2099-01-02"]')).not.toHaveAttribute("data-selected");
    expect(document.querySelector('[data-day="2099-01-02"] button')).toBeDisabled();
    expect(screen.queryByRole("button",{name:/^19:30/})).toBeNull();
    expect(screen.getByLabelText(orders.paymentMethod)).toHaveValue("GOTOWKA");
    if (!user) for (const [id,value] of Object.entries(guest)) expect(document.getElementById(id)).toHaveValue(value);
    expect(apiRequest).not.toHaveBeenCalled();
    await waitFor(()=>expect(getMonthlyAppointmentAvailability.mock.calls.length).toBeGreaterThan(1));
  });

});
