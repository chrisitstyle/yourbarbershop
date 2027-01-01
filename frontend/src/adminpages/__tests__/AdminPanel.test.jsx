import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { createMemoryRouter, MemoryRouter, RouterProvider } from "react-router-dom";
import { toast } from "sonner";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { apiRequest } from "../../api/httpClient";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import AddOffer from "../AddOffer";
import AdminPanel from "../AdminPanel";
import EditOffer from "../EditOffer";

vi.mock("../../auth/AuthContextValue", () => ({ useAuth: () => ({ user: {} }) }));

vi.mock("../../api/httpClient", () => ({ apiRequest: vi.fn() }));
vi.mock("../../api/supabaseApi", () => ({ useSupabaseClient: () => null, CDNURL: "" }));
vi.mock("sonner", () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

const { actions, common, menu, messages, orderCancellation } = en.admin;
const i18n = createInstance();
await i18n.init({ lng: "en", resources: { en: { translation: en }, pl: { translation: pl } } });

let client;
let invalidate;
beforeEach(async () => {
  await i18n.changeLanguage("en");
  vi.resetAllMocks();
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  invalidate = vi.spyOn(client, "invalidateQueries");
  apiRequest.mockResolvedValue({ data: [] });
});

afterEach(() => {
  client.clear();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function mount() {
  render(
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={["/adminpanel"]}>
          <AdminPanel />
        </MemoryRouter>
      </QueryClientProvider>
    </I18nextProvider>,
  );
}

const button = (name) => screen.getByRole("button", { name });

function select(group, action) {
  const toggle = button(group);
  fireEvent.click(toggle);
  const item = within(toggle.closest(".dropdown")).getByRole("button", { name: action });
  fireEvent.click(item);
  return item;
}

it.each(["pl", "en"])("opens every section and highlights its menu in %s", async (lng) => {
  await i18n.changeLanguage(lng);
  const a = i18n.getResourceBundle(lng, "translation").admin;
  apiRequest.mockImplementation(async (url) => {
    if (url.includes("/admin/refunds?")) return { data: { content: [], totalElements: 0 } };
    if (url.includes("/late-payments?")) return { data: { items: [], totalElements: 0 } };
    return { data: [], headers: { "x-total-count": "0" } };
  });
  mount();
  expect(screen.getByRole("heading", { name: a.panelTitle })).toBeVisible();
  expect(screen.getByText(a.panelDesc)).toBeVisible();
  expect(screen.getAllByRole("heading")).toHaveLength(1);

  for (const [group, action, heading] of [
    [a.menu.offers, a.actions.showOffers, a.offers.title],
    [a.menu.offers, a.actions.addOffer, a.offers.addTitle],
    [a.menu.users, a.actions.showUsers, a.users.title],
    [a.menu.users, a.actions.addUser, a.users.addTitle],
    [a.menu.orders, a.actions.showUserOrders, a.orders.title],
    [a.menu.orders, a.actions.showGuestOrders, a.guestOrders.title],
    [a.menu.payments, a.actions.showRefundHistory, a.refundHistory.title],
    [a.menu.payments, a.incidents.checkout, a.incidents.checkout],
    [a.menu.payments, a.incidents.late, a.incidents.late],
    [a.menu.gallery, a.actions.gallerySettings, a.gallery.title],
    [a.menu.audit, a.actions.showAudit, a.audit.title],
  ]) {
    const item = select(group, action);
    expect(await screen.findByRole("heading", { name: heading })).toBeVisible();
    expect(button(group)).toHaveClass("active");
    expect(button(group)).toHaveAttribute("aria-expanded", "false");
    expect(item).toHaveClass("active");
  }
});

it("toggles, switches and dismisses menus on a narrow screen", () => {
  vi.stubGlobal("innerWidth", 375);
  mount();
  const offers = button(menu.offers);
  const users = button(menu.users);
  expect(offers.closest(".flex-wrap")).toContainElement(users);
  expect(offers).toHaveAttribute("aria-haspopup", "true");
  fireEvent.click(offers);
  expect(offers).toHaveAttribute("aria-expanded", "true");
  fireEvent.click(offers);
  expect(offers).toHaveAttribute("aria-expanded", "false");
  fireEvent.click(offers);
  fireEvent.click(users);
  expect(offers).toHaveAttribute("aria-expanded", "false");
  expect(users).toHaveAttribute("aria-expanded", "true");
  fireEvent.keyDown(document, { key: "Escape" });
  expect(users).toHaveAttribute("aria-expanded", "false");
  fireEvent.click(users);
  fireEvent.mouseDown(screen.getByRole("heading"));
  expect(users).toHaveAttribute("aria-expanded", "false");
});

const offer = { kind: "Trim", cost: "40", durationMinutes: 35, bufferMinutes: 10 };
const user = { firstname: "Alex", lastname: "Test", email: "alex@example.com", role: "USER" };
const order = {
  offer, orderStatus: "NOWE", paymentMethod: "KARTA_ONLINE", paymentStatus: "OPLACONA",
};
const registered = { ...order, idOrder: 12, user };
const guest = { ...order, idGuestOrder: 13, firstname: "Sam", lastname: "Test" };

function fill(label, value) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

function submitOffer() {
  select(menu.offers, actions.addOffer);
  fill(en.admin.offers.kind, offer.kind);
  fill(en.admin.offers.cost, offer.cost);
  fill(en.common.durationMinutes, String(offer.durationMinutes));
  fill(en.common.bufferMinutes, String(offer.bufferMinutes));
  expect(screen.getByText(en.common.totalMinutes, { exact: false })).toHaveTextContent("45");
  const form = screen.getByLabelText(en.admin.offers.kind).form;
  fireEvent.click(within(form).getByRole("button"));
}

it("blocks a second submission while adding an offer and returns to the updated list", async () => {
  const request = Promise.withResolvers();
  apiRequest.mockReturnValueOnce(request.promise).mockResolvedValue({ data: [{ ...offer, idOffer: 1 }] });
  mount();
  submitOffer();
  expect(await screen.findByRole("button", { name: common.adding })).toBeDisabled();
  expect(screen.getByLabelText(en.admin.offers.kind)).toBeDisabled();
  expect(apiRequest).toHaveBeenCalledWith(
    expect.stringMatching(/\/offers$/), expect.objectContaining({ method: "POST", data: offer }),
  );
  expect(invalidate).not.toHaveBeenCalled();
  request.resolve({ data: {} });
  expect(await screen.findByText(offer.kind)).toBeVisible();
  expect(apiRequest).toHaveBeenCalledWith(expect.stringMatching(/\/offers$/));
  expect(client.getQueryData(["offers"])).toHaveLength(1);
  expect(screen.getByText("35")).toBeVisible();
  expect(screen.getByText("10")).toBeVisible();
  expect(screen.getByText("45")).toBeVisible();
  expect(invalidate).toHaveBeenCalledWith({ queryKey: ["offers"] });
  expect(toast.success).toHaveBeenCalledWith(messages.addOfferSuccess);
});

it("adds a user with the selected role and refreshes the users list", async () => {
  const payload = { ...user, password: "example", role: "ADMIN" };
  apiRequest.mockResolvedValue({ data: [{ ...user, idUser: 2 }] });
  mount();
  select(menu.users, actions.addUser);
  for (const key of ["firstname", "lastname", "email", "password"]) {
    fill(en.auth[key], payload[key]);
  }
  fill(en.admin.users.role, payload.role);
  fireEvent.click(button(en.admin.users.addBtn));
  expect(await screen.findByText(user.email)).toBeVisible();
  expect(apiRequest).toHaveBeenCalledWith(
    expect.stringMatching(/\/users$/), expect.objectContaining({ method: "POST", data: payload }),
  );
  expect(invalidate).toHaveBeenCalledWith({ queryKey: ["users"] });
  expect(toast.success).toHaveBeenCalledWith(messages.addUserSuccess);
});

it("keeps the form editable and its data intact after an API error", async () => {
  vi.spyOn(console, "error").mockImplementation(() => {});
  apiRequest.mockRejectedValueOnce({ data: "Duplicate service" });
  mount();
  submitOffer();
  await waitFor(() => expect(toast.error).toHaveBeenCalledWith("Duplicate service"));
  expect(screen.getByLabelText(en.admin.offers.kind)).toHaveValue(offer.kind);
  expect(screen.getByLabelText(en.admin.offers.cost)).toBeEnabled();
  expect(invalidate).not.toHaveBeenCalled();
  expect(toast.success).not.toHaveBeenCalled();
});

it.each([
  ["offers", menu.offers, actions.showOffers, { ...offer, idOffer: 10 }, "/offers/10", messages.deleteOfferSuccess],
  ["users", menu.users, actions.showUsers, { ...user, idUser: 11 }, "/users/11", messages.deleteUserSuccess],
  ["orders", menu.orders, actions.showUserOrders, registered, "/orders/12", messages.deleteOrderSuccess],
  ["guestOrders", menu.orders, actions.showGuestOrders, guest, "/guestorders/13", messages.deleteGuestOrderSuccess],
])("confirms deletion and invalidates only %s", async (key, group, action, row, path, message) => {
  apiRequest.mockResolvedValueOnce({ data: [row] });
  mount();
  select(group, action);
  fireEvent.click(await screen.findByTitle(common.delete));
  expect(apiRequest).toHaveBeenCalledTimes(1);
  const modal = within(await screen.findByRole("dialog"));
  fireEvent.click(modal.getByRole("button", { name: common.delete }));
  await waitFor(() => expect(toast.success).toHaveBeenCalledWith(message));
  expect(apiRequest).toHaveBeenCalledWith(expect.stringContaining(path), expect.objectContaining({ method: "DELETE" }));
  expect(invalidate).toHaveBeenCalledTimes(1);
  expect(invalidate).toHaveBeenCalledWith({ queryKey: [key] });
  await waitFor(() => expect(screen.queryByTitle(common.delete)).toBeNull());
});

it.each([
  [actions.showUserOrders, registered, "/admin/orders/12/cancel"],
  [actions.showGuestOrders, guest, "/admin/guest-orders/13/cancel"],
])("confirms cancellation once and reads the refund status for %s", async (action, row, path) => {
  const refund = { refundId: 51, status: "PENDING" };
  apiRequest.mockResolvedValueOnce({ data: [row] })
    .mockResolvedValueOnce({ data: { refund } })
    .mockResolvedValueOnce({ data: [{ ...row, orderStatus: "ANULOWANE" }] })
    .mockResolvedValueOnce({ data: { ...refund, status: "SUCCEEDED" } });
  mount();
  select(menu.orders, action);
  fireEvent.click(await screen.findByRole("button", { name: orderCancellation.cancelReservation }));
  const modal = within(await screen.findByRole("dialog"));
  expect(apiRequest).toHaveBeenCalledTimes(1);
  fireEvent.click(modal.getByRole("button", { name: orderCancellation.cancelAndRefund }));
  expect(await modal.findByText(orderCancellation.refundPending)).toBeVisible();
  expect(apiRequest).toHaveBeenNthCalledWith(2, expect.stringContaining(path), { method: "POST" });
  expect(apiRequest.mock.calls[2]).toEqual(apiRequest.mock.calls[0]);
  fireEvent.click(modal.getByRole("button", { name: orderCancellation.refreshRefundStatus }));
  expect(await modal.findByText(orderCancellation.refundSucceeded)).toBeVisible();
  expect(apiRequest).toHaveBeenLastCalledWith(expect.stringMatching(/\/admin\/refunds\/51$/));
  expect(apiRequest).toHaveBeenCalledTimes(4);
});

it("warns about an uncertain cancellation and refreshes without retrying", async () => {
  vi.spyOn(console, "error").mockImplementation(() => {});
  apiRequest.mockResolvedValueOnce({ data: [registered] })
    .mockRejectedValueOnce(new Error("Timeout"))
    .mockResolvedValueOnce({ data: [registered] });
  mount();
  select(menu.orders, actions.showUserOrders);
  fireEvent.click(await screen.findByRole("button", { name: orderCancellation.cancelReservation }));
  const modal = within(await screen.findByRole("dialog"));
  fireEvent.click(modal.getByRole("button", { name: orderCancellation.cancelAndRefund }));
  expect(await modal.findByText(orderCancellation.uncertainOutcomeWarning)).toBeVisible();
  expect(modal.queryByRole("button", { name: orderCancellation.cancelAndRefund })).toBeNull();
  expect(apiRequest).toHaveBeenCalledTimes(3);
  expect(apiRequest.mock.calls[2]).toEqual(apiRequest.mock.calls[0]);
});

it("defaults to 30/0 and enforces required times, five-minute steps and bounds", () => {
  mount();
  select(menu.offers, actions.addOffer);
  const duration = screen.getByLabelText(en.common.durationMinutes);
  const buffer = screen.getByLabelText(en.common.bufferMinutes);
  const total = screen.getByText(en.common.totalMinutes, { exact: false });
  expect(total).toHaveTextContent("30");
  expect(duration).toHaveValue(30);
  expect(buffer).toHaveValue(0);
  fill(en.common.durationMinutes, "");
  fill(en.common.bufferMinutes, "");
  expect(duration).toBeInvalid();
  expect(buffer).toBeInvalid();
  expect(total).toHaveTextContent("—");
  fill(en.common.bufferMinutes, "0");
  for (const value of ["0", "7", "185"]) {
    fill(en.common.durationMinutes, value);
    expect(duration).toBeInvalid();
    expect(total).toHaveTextContent("—");
  }
  fill(en.common.durationMinutes, "180");
  expect(duration).toBeValid();
  for (const value of ["-5", "1", "35"]) {
    fill(en.common.bufferMinutes, value);
    expect(buffer).toBeInvalid();
    expect(total).toHaveTextContent("—");
  }
  fill(en.common.bufferMinutes, "30");
  expect(buffer).toBeValid();
  expect(screen.getByText(en.common.totalMinutes, { exact: false })).toHaveTextContent("210");
});

it("edits duration and keeps an explicit zero buffer", async () => {
  const state = { offerData: { ...offer, idOffer: 3 } };
  render(
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[{ pathname: "/edit", state }]}>
          <EditOffer />
        </MemoryRouter>
      </QueryClientProvider>
    </I18nextProvider>,
  );
  expect(screen.getByLabelText(en.common.durationMinutes)).toHaveValue(35);
  expect(screen.getByLabelText(en.common.bufferMinutes)).toHaveValue(10);
  fill(en.common.durationMinutes, "50");
  fill(en.common.bufferMinutes, "0");
  fireEvent.submit(screen.getByLabelText(en.common.durationMinutes).form);
  await waitFor(() => expect(apiRequest).toHaveBeenCalledWith(
    expect.stringMatching(/\/offers\/3$/),
    expect.objectContaining({ method: "PUT", data: { ...offer, durationMinutes: 50, bufferMinutes: 0 } }),
  ));
});

function renderOfferForm(editing) {
  const state = editing ? { offerData: { ...offer, cost: 40, idOffer: 3 } } : {};
  render(
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[{ pathname: "/offer", state }]}>
          {editing ? <EditOffer /> : <AddOffer onAddOffer={apiRequest} />}
        </MemoryRouter>
      </QueryClientProvider>
    </I18nextProvider>,
  );
}

it.each([["pl", true], ["en", false], ["en", true], ["pl", false]])(
  "validates pasted names and decimal prices in %s (editing: %s)",
  async (language, editing) => {
    await i18n.changeLanguage(language);
    const labels = language === "pl" ? pl : en;
    const keyboard = userEvent.setup();
    renderOfferForm(editing);
    const kind = screen.getByLabelText(labels.admin.offers.kind);
    const cost = screen.getByLabelText(labels.admin.offers.cost);
    const longName = "Ł".repeat(45) + "😀";

    await keyboard.clear(kind);
    await keyboard.paste(longName);
    expect(kind).toHaveValue(longName);
    await keyboard.clear(cost);
    await keyboard.type(cost, "12,");
    expect(cost).toHaveValue("12,");
    fireEvent.submit(cost.form);
    expect(kind).toHaveFocus();
    expect(kind).toHaveAccessibleDescription(i18n.t("validation.offerKindLength", { max: 45 }));
    expect(cost).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByText(labels.validation.offerCostFormat)).toBeVisible();

    fill(labels.admin.offers.kind, longName.slice(1));
    fill(labels.admin.offers.cost, "12.345");
    expect(screen.getByText(labels.validation.offerCostPrecision)).toBeVisible();
    expect(within(cost.form).getAllByRole("alert")).toHaveLength(1);
    fireEvent.submit(cost.form);
    expect(apiRequest).not.toHaveBeenCalled();

    fill(labels.admin.offers.cost, "12,340");
    expect(cost).toHaveAttribute("aria-invalid", "false");
    expect(cost).toHaveAccessibleDescription(editing ? labels.admin.offers.costHint : labels.admin.offers.costHelp);
    fireEvent.submit(cost.form);
    await waitFor(() => expect(apiRequest).toHaveBeenCalledTimes(1));
    const args = apiRequest.mock.calls[0];
    expect(editing ? args[1].data : args[0]).toEqual({
      kind: longName.slice(1), cost: "12.340",
      durationMinutes: editing ? 35 : 30, bufferMinutes: editing ? 10 : 0,
    });
  },
);

it.each([true, false])("preserves cleared times and server errors until corrected (editing: %s)", async (editing) => {
  apiRequest.mockRejectedValueOnce({ response: { status: 400, data: { cost: "Invalid price" } } });
  renderOfferForm(editing);
  const cost = screen.getByLabelText(en.admin.offers.cost);
  const duration = screen.getByLabelText(en.common.durationMinutes);
  const buffer = screen.getByLabelText(en.common.bufferMinutes);
  fill(en.admin.offers.kind, "Trim");
  fill(en.admin.offers.cost, "15,50");
  fill(en.common.durationMinutes, "");
  fill(en.common.bufferMinutes, "");
  fireEvent.submit(cost.form);
  expect(duration).toHaveValue(null);
  expect(buffer).toHaveValue(null);
  expect(screen.getAllByText(en.validation.offerRequired)).toHaveLength(2);
  expect(apiRequest).not.toHaveBeenCalled();

  fill(en.common.durationMinutes, "60");
  fill(en.common.bufferMinutes, "15");
  fireEvent.submit(cost.form);
  expect(await screen.findByText("Invalid price")).toBeVisible();
  expect(toast.error).not.toHaveBeenCalled();
  expect(invalidate).not.toHaveBeenCalled();
  expect(cost).toHaveValue("15,50");
  expect(duration).toHaveValue(60);
  expect(buffer).toHaveValue(15);

  fill(en.admin.offers.cost, "25");
  expect(screen.queryByText("Invalid price")).toBeNull();
  fireEvent.submit(cost.form);
  await waitFor(() => expect(invalidate).toHaveBeenCalledTimes(1));
  if (!editing) {
    expect(duration).toHaveValue(30);
    expect(buffer).toHaveValue(0);
    expect(cost).toHaveValue("");
  }
});

it("keeps the draft on refresh and loads a different offer when its ID changes", async () => {
  const first = { ...offer, idOffer: 3 };
  const second = { idOffer: 4, kind: "Beard", cost: 65, durationMinutes: 25, bufferMinutes: 5 };
  const router = createMemoryRouter(
    [{ path: "/edit", element: <EditOffer /> }],
    { initialEntries: [{ pathname: "/edit", state: { offerData: first } }] },
  );

  render(
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </I18nextProvider>,
  );

  fill(en.admin.offers.kind, "Draft");
  fill(en.admin.offers.cost, "12,345");
  fireEvent.submit(screen.getByLabelText(en.admin.offers.cost).form);

  const refresh = { ...first, kind: "Updated on server", cost: 50 };
  await act(() => router.navigate("/edit", { state: { offerData: refresh } }));
  expect(screen.getByLabelText(en.admin.offers.kind)).toHaveValue("Draft");
  expect(screen.getByLabelText(en.admin.offers.cost)).toHaveValue("12,345");
  expect(screen.getByText(en.validation.offerCostPrecision)).toBeVisible();

  await act(() => router.navigate("/edit", { state: { offerData: second } }));
  expect(screen.getByLabelText(en.admin.offers.kind)).toHaveValue(second.kind);
  expect(screen.getByLabelText(en.admin.offers.cost)).toHaveValue(String(second.cost));
  expect(screen.getByLabelText(en.common.durationMinutes)).toHaveValue(second.durationMinutes);
  expect(screen.getByLabelText(en.common.bufferMinutes)).toHaveValue(second.bufferMinutes);
  expect(screen.queryByText(en.validation.offerCostPrecision)).toBeNull();
  expect(apiRequest).not.toHaveBeenCalled();
});
