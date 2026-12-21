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
import { getOffers } from "../../api/offerService";
import { AuthContext } from "../../auth/AuthContextValue";
import { createTestQueryClient } from "../../hooks/__tests__/wrapper";
import RegisterOrderLoggedForm from "../RegisterOrderLoggedForm";
import RegisterOrderWithoutAccForm from "../RegisterOrderWithoutAccForm";

vi.mock("../../api/httpClient", () => ({ apiRequest: vi.fn() }));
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
    const client = createTestQueryClient();
    const invalidate = vi.spyOn(client, "invalidateQueries");
    const onSuccess = vi.fn();
    const uuid = vi.spyOn(globalThis.crypto, "randomUUID");
    const i18n = createInstance();
    await i18n.init({ lng, resources: { [lng]: { translation } } });
    getOffers.mockReturnValue(offersPromise);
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

  async function fillForm() {
    const context = await setup();
    const service = await screen.findByLabelText(orders.selectService);
    const date = screen.getByLabelText(orders.selectDate);
    const hour = screen.getByLabelText(user ? orders.selectTimeFull : orders.selectTime);
    const minute = document.getElementById("selectminute");
    const payment = screen.getByLabelText(orders.paymentMethod);
    const submit = screen.getByRole("button", { name: orders.registerBtn });
    if (!user) {
      for (const [id, value] of Object.entries(guest)) {
        fireEvent.change(document.getElementById(id), { target: { value } });
      }
    }
    fireEvent.change(service, { target: { value: "3" } });
    fireEvent.change(date, { target: { value: "2099-01-02" } });
    fireEvent.change(hour, { target: { value: "19" } });
    fireEvent.change(minute, { target: { value: "30" } });
    return { ...context, service, date, hour, minute, payment, submit };
  }

  function expectInvalidations(invalidate) {
    expect(invalidate.mock.calls).toEqual(keys.map((queryKey) => [{ queryKey }]));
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
    const date = screen.getByLabelText(orders.selectDate);
    expect(date).toBeInvalid();
    expect(date.min).toBe("2026-12-20");
    vi.setSystemTime(new Date("2026-12-20T23:00:00Z"));
    fireEvent(document, new Event("visibilitychange"));
    expect(date.min).toBe("2026-12-21");
    expect(document.getElementById("selecthour")).toHaveValue("8");
    expect(document.getElementById("selectminute")).toHaveValue("0");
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

  it("blocks elapsed Warsaw slots and retains a selection that expires while away", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-20T14:00:00Z"));
    const { date, hour, minute, submit, uuid } = await fillForm();
    fireEvent.change(date, { target: { value: "2026-12-20" } });
    expect(hour.querySelector('[value="14"]')).toBeDisabled();
    expect(hour.querySelector('[value="15"]')).toBeEnabled();
    fireEvent.change(hour, { target: { value: "15" } });
    expect(minute.querySelector('[value="0"]')).toBeDisabled();
    expect(minute.querySelector('[value="30"]')).toBeEnabled();
    expect(submit).toBeEnabled();

    vi.setSystemTime(new Date("2026-12-20T14:30:00Z"));
    fireEvent(document, new Event("visibilitychange"));
    expect(hour).toHaveValue("15");
    expect(minute).toHaveValue("30");
    expect(submit).toBeDisabled();
    expect(screen.getByRole("alert")).toHaveTextContent(orders.visitMustBeFuture);

    vi.setSystemTime(new Date("2026-12-20T18:30:00Z"));
    fireEvent(document, new Event("visibilitychange"));
    expect([...hour.options].every((option) => option.disabled)).toBe(true);
    fireEvent.change(date, { target: { value: "2026-12-21" } });
    expect(submit).toBeEnabled();
    expect(screen.queryByRole("alert")).toBeNull();

    vi.setSystemTime(new Date("2026-12-21T14:30:00Z"));
    fireEvent.submit(submit.form);
    expect(submit).toBeDisabled();
    expect(uuid).not.toHaveBeenCalled();
    expect(apiRequest).not.toHaveBeenCalled();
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

  it("reuses the key after an uncertain result and a conflict until the payload changes", async () => {
    const logError = vi.spyOn(console, "error").mockImplementation(() => {});
    apiRequest
      .mockRejectedValueOnce(new Error("Timeout"))
      .mockRejectedValueOnce({ response: { status: 409, data: "Slot taken" } })
      .mockRejectedValueOnce({ response: { data: {} } })
      .mockResolvedValueOnce({ data: {} });
    const { actor, submit, invalidate, onSuccess, service, date, hour, minute, payment, uuid } =
      await fillForm();
    async function fail(message) {
      await actor.click(submit);
      await waitFor(() => expect(toast.error).toHaveBeenLastCalledWith(message));
      await waitFor(() => expect(submit).toBeEnabled());
      expect(invalidate).not.toHaveBeenCalled();
      expect(onSuccess).not.toHaveBeenCalled();
    }
    await fail("Timeout");
    await fail("Slot taken");
    expect(apiRequest.mock.calls[1]).toEqual(apiRequest.mock.calls[0]);
    expect(uuid).toHaveBeenCalledTimes(1);
    await actor.selectOptions(service, "8");
    fireEvent.change(date, { target: { value: "2099-01-03" } });
    expect(hour).toHaveValue("19");
    expect(minute).toHaveValue("30");
    await actor.selectOptions(hour, "9");
    await actor.selectOptions(minute, "0");
    expect(uuid).toHaveBeenCalledTimes(1);
    await fail(orders.errorMessage);
    expect(apiRequest.mock.calls[2][1].data).toMatchObject({
      idOffer: 8, visitDate: "2099-01-03T09:00:00",
    });
    expect(uuid).toHaveBeenCalledTimes(2);
    if (user) await actor.selectOptions(payment, "KARTA_NA_MIEJSCU");
    else fireEvent.change(screen.getByLabelText(auth.email), { target: { value: "new@example.com" } });
    await actor.click(submit);
    await waitFor(() => expect(onSuccess).toHaveBeenCalledTimes(1));
    expect(logError).toHaveBeenCalledTimes(3);
    expect(uuid).toHaveBeenCalledTimes(3);
    const requests = apiRequest.mock.calls.map(([, options]) => options);
    expect(requests[3].data).toMatchObject(user
      ? { paymentMethod: "KARTA_NA_MIEJSCU" }
      : { email: "new@example.com" });
    expect(new Set(requests.map((r) => r.headers["Idempotency-Key"])).size).toBe(3);
  });
});
