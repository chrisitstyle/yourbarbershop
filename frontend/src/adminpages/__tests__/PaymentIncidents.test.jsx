import { act, fireEvent, render, renderHook, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { apiRequest } from "../../api/httpClient";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import { AuthContext } from "../../auth/AuthContextValue";
import { useIncident } from "../../hooks/usePaymentIncidents";
import AdminRoute from "../../routes/AdminRoute";
import AdminPanel from "../AdminPanel";
import PaymentIncidents from "../PaymentIncidents";

vi.mock("../../api/httpClient", () => ({ apiRequest: vi.fn() }));
vi.mock("../GallerySettings", () => ({ default: () => null }));

const checkout = { idPayment: 31, reservationType: "GUEST_ORDER", reservationId: 71,
  paymentMethod: "BLIK_ONLINE", amount: 98, currency: "PLN", paymentStatus: "OCZEKUJE_NA_PLATNOSC",
  reservationStatus: "NOWE", checkoutReviewDueAt: "2020-03-10T12:00:00Z",
  captured: false, attemptCount: 6, checkoutReviewReason: "RETRY_LIMIT", absenceAvailable: true };
const late = { incidentId: 11, paymentId: 31, reservationType: "ORDER", reservationId: 71,
  paymentMethod: "KARTA_ONLINE", amount: 98, currency: "PLN", paymentStatus: "WYGASLA",
  reservationStatus: "ANULOWANE", handlingStatus: "AWAITING_DECISION", refundAvailable: true };
const refund = { refundId: 51, amount: 98, currency: "PLN", status: "PENDING", lateCaptureIncidentId: 11 };
const wrap = (data, total = 1) => ({ data, headers: { "x-total-count": String(total) } });
const i18n = createInstance();
await i18n.init({ lng: "en", resources: { en: { translation: en }, pl: { translation: pl } } });

let client;
beforeEach(() => {
  vi.resetAllMocks();
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(() => client.clear());

function mount(ui) {
  return render(<I18nextProvider i18n={i18n}><QueryClientProvider client={client}>
    <MemoryRouter>{ui}</MemoryRouter>
  </QueryClientProvider></I18nextProvider>);
}

function serve(kind, initial, handlePost, total = 1) {
  let current = initial;
  const posts = [];
  apiRequest.mockImplementation(async (url, options = {}) => {
    if (options.method === "POST") {
      posts.push({ url, options });
      const { record, result } = await handlePost(current);
      current = record;
      return wrap(result);
    }
    if (url.includes("/admin/refunds?")) return wrap({ content: [{ ...refund, reservationId: 71, reservationType: "REGISTERED" }], totalElements: 1 });
    if (url.endsWith("/admin/refunds/51")) return wrap(refund);
    if (!url.includes("?")) return wrap(current);
    const items = current && (kind === "late" || current.paymentStatus === checkout.paymentStatus) ? [current] : [];
    return kind === "late" ? wrap({ items, totalElements: total }) : wrap(items, items.length ? total : 0);
  });
  return posts;
}

async function openDetails(kind) {
  mount(<PaymentIncidents kind={kind} />);
  fireEvent.click(await screen.findByRole("button", { name: en.admin.refundHistory.viewDetails }));
  const modal = within(await screen.findByRole("dialog"));
  await modal.findByText("98.00", { exact: false });
  return modal;
}
const button = (scope, name) => scope.getByRole("button", { name });

it.each([["checkout", checkout], ["late", late]])("filters and pages %s on the server", async (kind, record) => {
  serve(kind, record, null, 11);
  mount(<PaymentIncidents kind={kind} />);
  await screen.findByText("Matching incidents: 11");
  fireEvent.click(button(screen, "2"));
  await waitFor(() => expect(apiRequest.mock.lastCall[0]).toContain("page=1"));
  fireEvent.change(screen.getByLabelText("Booking ID"), { target: { value: "71" } });
  fireEvent.change(screen.getByLabelText("Payment method"), { target: { value: "BLIK_ONLINE" } });
  if (kind === "late") {
    fireEvent.change(screen.getByLabelText("Booking type"), { target: { value: "GUEST_ORDER" } });
    fireEvent.change(screen.getByLabelText("Incident handling status"), { target: { value: "PROCESSING" } });
  }
  fireEvent.click(button(screen, "Apply filters"));
  await waitFor(() => expect(apiRequest.mock.lastCall[0]).toContain("reservationId=71"));
  expect(apiRequest.mock.lastCall[0]).toContain("page=0");
  expect(apiRequest.mock.lastCall[0]).toContain("paymentMethod=BLIK_ONLINE");
  if (kind === "late") expect(apiRequest.mock.lastCall[0]).toMatch(/reservationType=GUEST_ORDER.*handlingStatus=PROCESSING/);
  fireEvent.click(button(screen, "Reset filters"));
  expect(screen.getByLabelText("Booking ID")).toHaveValue("");
  await waitFor(() => expect(apiRequest.mock.lastCall[0]).toMatch(/page=0&size=10$/));
});

it("shows overdue Checkout, verifies the session and leaves UNKNOWN open", async () => {
  const posts = serve("checkout", checkout, (record) => ({ record, result: "UNKNOWN" }));
  const modal = await openDetails("checkout");
  expect(screen.getByText("Overdue")).toBeInTheDocument();
  expect(modal.getByText(/10 Mar 2020, 13:00/)).toHaveAttribute("datetime", checkout.checkoutReviewDueAt);
  fireEvent.change(modal.getByRole("textbox", { name: "Stripe Checkout Session ID" }), { target: { value: "cs_test_abc" } });
  fireEvent.click(button(modal, "Verify Stripe session"));
  expect(await modal.findByText(en.admin.incidents.outcomes.unknown)).toBeVisible();
  expect(posts).toEqual([{ url: expect.stringMatching(/31\/verify-session$/), options: { method: "POST", data: { sessionId: "cs_test_abc" } } }]);
});

it.each([
  ["OPLACONA", "NOWE", "paid"],
  ["WYGASLA", "ANULOWANE", "lateCapture"],
])("reads the captured payment status %s after TERMINAL", async (paymentStatus, reservationStatus, outcome) => {
  serve("checkout", { ...checkout, stripeCheckoutSessionId: "cs_test" }, (current) => ({
    record: { ...current, paymentStatus, reservationStatus, captured: true }, result: "TERMINAL",
  }));
  const modal = await openDetails("checkout");
  fireEvent.click(button(modal, "Verify Stripe session"));
  expect(await modal.findByText(en.admin.incidents.outcomes[outcome])).toBeVisible();
  expect(modal.queryByText(en.admin.incidents.outcomes.expired)).toBeNull();
});

it("requires a case reference and evidence, then reads the closed Checkout incident", async () => {
  const posts = serve("checkout", checkout, (record) => ({
    record: { ...record, paymentStatus: "WYGASLA", reservationStatus: "ANULOWANE", absenceAvailable: false },
  }));
  const modal = await openDetails("checkout");
  const release = button(modal, en.admin.incidents.confirmAbsence);
  expect(release).toBeDisabled();
  fireEvent.change(modal.getByLabelText("Stripe Support case reference"), { target: { value: "CASE-12345" } });
  expect(release).toBeDisabled();
  fireEvent.click(modal.getByRole("checkbox"));
  fireEvent.click(release);
  expect(await modal.findByText(en.admin.incidents.outcomes.expired)).toBeVisible();
  expect(posts[0].options.data).toEqual({ stripeSupportCase: "CASE-12345" });
  expect(modal.queryByRole("checkbox")).not.toBeInTheDocument();
  expect(await screen.findByText(en.admin.common.noResults)).toBeInTheDocument();
});

it("honors Checkout eligibility and displays a rejected verification", async () => {
  serve("checkout", { ...checkout, absenceAvailable: false, stripeCheckoutSessionId: "cs_other" }, () => {
    throw Object.assign(new Error(), { status: 409 });
  });
  const modal = await openDetails("checkout");
  expect(modal.getByRole("checkbox")).toBeDisabled();
  fireEvent.click(button(modal, "Verify Stripe session"));
  expect(await modal.findByText(en.admin.incidents.errors[409])).toBeVisible();
  expect(modal.queryByText(en.admin.incidents.outcomes.paid)).not.toBeInTheDocument();
});

it.each([["PENDING", "PROCESSING"], ["SUCCEEDED", "RESOLVED"], ["FAILED", "NEEDS_REVIEW"]])(
  "confirms a full refund once and presents the returned %s state", async (refundStatus, handlingStatus) => {
    let finish;
    const posts = serve("late", late, () => new Promise((resolve) => { finish = resolve; }));
    client.setQueryData(["adminRefundHistory"], {});
    const modal = await openDetails("late");
    fireEvent.click(button(modal, "Refund payment"));
    expect(modal.getByText(en.admin.incidents.refundWarning)).toBeVisible();
    expect(modal.queryByRole("textbox")).not.toBeInTheDocument();
    const confirm = button(modal, "Confirm operation");
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0]).toEqual({ url: expect.stringMatching(/late-payments\/11\/refund$/), options: { method: "POST" } });
    const result = { ...late, refundAvailable: false, refundId: 51, refundStatus, handlingStatus };
    await act(async () => finish({ record: result, result }));
    await waitFor(() => expect(modal.getByRole("status")).toHaveTextContent(en.enums[handlingStatus]));
    expect(modal.getByRole("status")).toHaveTextContent(en.admin.orderCancellation.refundStatuses[refundStatus]);
    expect(client.getQueryState(["adminRefundHistory"]).isInvalidated).toBe(true);
    fireEvent.click(button(modal, en.admin.refundHistory.viewReservationRefund));
    expect(await screen.findByText("Open incident #11")).toBeVisible();
    fireEvent.click(button(screen, "Open incident #11"));
    expect(await screen.findByRole("dialog", { name: "Late payment · incident #11" })).toBeVisible();
  });

it.each([409, 502])("rechecks separately and refreshes the incident after HTTP %s", async (status) => {
  const posts = serve("late", { ...late, handlingStatus: "NEEDS_REVIEW", refundAvailable: false,
    recheckAvailable: true, reviewReason: "PARTIAL_OR_UNVERIFIED_REFUND" }, () => {
    throw Object.assign(new Error(), { status });
  });
  const modal = await openDetails("late");
  expect(modal.queryByRole("button", { name: "Refund payment" })).toBeNull();
  expect(modal.getByText(en.admin.incidents.reasons.PARTIAL_OR_UNVERIFIED_REFUND)).toBeVisible();
  fireEvent.click(button(modal, "Recheck refund"));
  expect(modal.getByText(en.admin.incidents.recheckWarning)).toBeVisible();
  fireEvent.click(button(modal, "Confirm operation"));
  expect(await modal.findByText(en.admin.incidents.errors[status])).toBeVisible();
  expect(posts).toHaveLength(1);
  expect(apiRequest.mock.calls.filter(([url]) => url.endsWith("/late-payments/11")).length).toBeGreaterThan(1);
});

it.each([["BLIK_ONLINE", "GUEST_ORDER"], ["KARTA_ONLINE", "ORDER"]])(
  "identifies %s and %s in the late payment list and detail", async (paymentMethod, reservationType) => {
    serve("late", { ...late, paymentMethod, reservationType });
    const modal = await openDetails("late");
    expect(modal.getByText(en.enums[paymentMethod])).toBeVisible();
    expect(modal.getByText(en.enums[reservationType])).toBeVisible();
    const row = screen.getByText("11", { selector: "td > div", exact: true }).closest("tr");
    expect(within(row).getByText(en.enums[paymentMethod])).toBeInTheDocument();
    expect(within(row).getByText(en.enums[reservationType])).toBeInTheDocument();
  });

it("keeps actions disabled for an unrecognized handling state", async () => {
  serve("late", { ...late, handlingStatus: "NEW_STATE" });
  const modal = await openDetails("late");
  expect(button(modal, "Refund payment")).toBeDisabled();
});

it("shows a list error and allows refreshing to an empty result", async () => {
  apiRequest.mockRejectedValueOnce(new Error()).mockResolvedValue(wrap([], 0));
  mount(<PaymentIncidents kind="checkout" />);
  expect(await screen.findByRole("alert")).toBeVisible();
  fireEvent.click(button(screen, "Refresh"));
  expect(await screen.findByText(en.admin.common.noResults)).toBeVisible();
});

it.each(["pl", "en"])("opens all three payment views from the existing admin menu in %s", async (lng) => {
  const tr = lng === "pl" ? pl : en;
  await i18n.changeLanguage(lng);
  try {
    serve("late", late);
    mount(<AdminPanel />);
    const menu = button(screen, tr.admin.menu.payments);
    fireEvent.click(menu);
    fireEvent.click(button(screen, tr.admin.actions.showRefundHistory));
    fireEvent.click(await screen.findByRole("button", { name: tr.admin.refundHistory.viewDetails }));
    fireEvent.click(await screen.findByRole("button", { name: tr.admin.incidents.openIncident.replace("{{id}}", 11) }));
    expect(await screen.findByRole("dialog", { name: tr.admin.incidents.detail.late.replace("{{id}}", 11) })).toBeVisible();
    fireEvent.click(button(within(screen.getByRole("dialog")), tr.admin.refundDetails.close));
    apiRequest.mockResolvedValue(wrap([], 0));
    fireEvent.click(menu);
    fireEvent.click(button(screen, tr.admin.incidents.checkout));
    expect(await screen.findByText(tr.admin.common.noResults)).toBeVisible();
    expect(screen.queryByRole("heading", { name: tr.admin.refundHistory.title })).toBeNull();
  } finally { await act(() => i18n.changeLanguage("en")); }
});

it.each([null, { role: "USER" }])("protects the existing admin route for %j", (user) => {
  mount(<AuthContext.Provider value={{ user, isLoggedIn: !!user, authLoading: false }}>
    <Routes>
      <Route element={<AdminRoute />}><Route index element={<AdminPanel />} /></Route>
      <Route path="/login" element={<p>Login</p>} />
    </Routes>
  </AuthContext.Provider>);
  expect(screen.getByText("Login")).toBeVisible();
  expect(apiRequest).not.toHaveBeenCalled();
});

it("polls GET while pending and stops at completion or unmount", async () => {
  vi.useFakeTimers();
  try {
    apiRequest.mockResolvedValueOnce(wrap({ ...late, refundStatus: "PENDING" }))
      .mockResolvedValue(wrap({ ...late, refundStatus: "SUCCEEDED" }));
    const wrapper = ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>;
    const hook = renderHook(() => useIncident("late", 11), { wrapper });
    await act(async () => { await vi.advanceTimersByTimeAsync(30_100); });
    expect(apiRequest).toHaveBeenCalledTimes(2);
    await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });
    expect(apiRequest).toHaveBeenCalledTimes(2);
    act(() => client.setQueryData(["paymentIncident", "late", 11], { ...late, refundStatus: "PENDING" }));
    hook.unmount();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(apiRequest).toHaveBeenCalledTimes(2);
    expect(apiRequest.mock.calls.every(([, options]) => !options.method)).toBe(true);
  } finally { vi.useRealTimers(); }
});
