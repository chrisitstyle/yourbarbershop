import { act, fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { getPaymentLinkStatus, resolvePaymentCheckout } from "../../api/paymentService";
import PaymentLink from "../PaymentLink";

vi.mock("../../api/paymentService", () => ({
  getPaymentLinkStatus: vi.fn(),
  resolvePaymentCheckout: vi.fn(),
}));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key) => key, i18n: { language: "en" } }),
}));

const snapshot = {
  serverTime: "2030-01-01T10:00:00Z",
  holdUntil: "2030-01-01T10:01:02Z",
  paymentStatus: "OCZEKUJE_NA_PLATNOSC",
  orderStatus: "NOWE",
};

async function openLink() {
  const view = render(
    <MemoryRouter initialEntries={["/payment/signed"]}>
      <Routes><Route path="/payment/:token" element={<PaymentLink />} /></Routes>
    </MemoryRouter>,
  );
  await act(async () => {});
  return view;
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date", "performance", "setInterval", "clearInterval"] });
  vi.setSystemTime(new Date("2040-01-01"));
  getPaymentLinkStatus.mockResolvedValue(snapshot);
});

afterEach(() => {
  vi.useRealTimers();
  vi.resetAllMocks();
});

it("uses server time despite client clock skew, ticks every second and resumes after reload", async () => {
  const view = await openLink();
  expect(screen.getByRole("timer")).toHaveTextContent("01:02");
  act(() => vi.advanceTimersByTime(1000));
  expect(screen.getByRole("timer")).toHaveTextContent("01:01");
  view.unmount();
  getPaymentLinkStatus.mockResolvedValue({ ...snapshot, serverTime: "2030-01-01T10:00:58Z" });
  await openLink();
  expect(screen.getByRole("timer")).toHaveTextContent("00:04");
});

it("blocks checkout at zero, checks status once and displays the server result", async () => {
  getPaymentLinkStatus.mockResolvedValueOnce({ ...snapshot, serverTime: "2030-01-01T10:01:01Z" });
  let finishRefresh;
  getPaymentLinkStatus.mockImplementationOnce(() => new Promise(resolve => { finishRefresh = resolve; }));
  await openLink();
  const button = screen.getByRole("button", { name: "payment.continuePayment" });
  expect(button).toBeEnabled();
  act(() => vi.advanceTimersByTime(1000));
  expect(screen.getByRole("timer")).toHaveTextContent("00:00");
  expect(screen.getByText("payment.deadlinePassed")).toBeVisible();
  expect(button).toBeDisabled();
  fireEvent.click(button);
  expect(resolvePaymentCheckout).not.toHaveBeenCalled();
  await act(async () => finishRefresh({ ...snapshot, paymentStatus: "OPLACONA" }));
  expect(screen.getByText("enums.OPLACONA")).toBeVisible();
  act(() => vi.advanceTimersByTime(3000));
  expect(getPaymentLinkStatus).toHaveBeenCalledTimes(2);
});

it("shows the stored deadline but disables checkout during server review", async () => {
  getPaymentLinkStatus.mockResolvedValue({ ...snapshot, underReview: true });
  await openLink();
  expect(screen.getByText("payment.underReview")).toBeVisible();
  expect(screen.getByRole("timer")).toHaveTextContent("01:02");
  expect(screen.getByRole("button", { name: "payment.continuePayment" })).toBeDisabled();
});

it("keeps an expired link disabled when reopened", async () => {
  getPaymentLinkStatus.mockResolvedValue({ ...snapshot, serverTime: snapshot.holdUntil });
  await openLink();
  expect(screen.getByText("payment.deadlinePassed")).toBeVisible();
  expect(screen.getByRole("button", { name: "payment.continuePayment" })).toBeDisabled();
});
