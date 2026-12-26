import { render, screen, within } from "@testing-library/react";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { expect, it } from "vitest";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import BookingSummary from "../BookingSummary";

const offer = { kind: "Fixture haircut", cost: 89.99, durationMinutes: 35, bufferMinutes: 10 };
async function renderSummary(lng, props) {
  const i18n = createInstance();
  await i18n.init({ lng, resources: { en: { translation: en }, pl: { translation: pl } } });
  return render(<I18nextProvider i18n={i18n}><BookingSummary {...props} /></I18nextProvider>);
}

it.each([
  ["pl", "2030-09-04T12:00:00", 35, 89.99, "środa, 4 września 2030", "12:00–12:35", "89,99 zł"],
  ["en", "2030-09-04T14:15:00", 45, 80, "Wednesday, September 4, 2030", "14:15–15:00", "PLN 80"],
  ["en", "2030-09-04T16:30:00", 60, 120.5, "Wednesday, September 4, 2030", "16:30–17:30", "PLN 120.50"],
  ["pl", "2030-09-04T18:45:00", 75, 120, "środa, 4 września 2030", "18:45–20:00", "120 zł"],
  ["en", "2030-09-04T23:45:00", 35, 80, "Wednesday, September 4, 2030", "23:45–00:20", "PLN 80"],
])("formats local booking fields for %s and %s", async (lng, visitDate, durationMinutes, cost, date, range, price) => {
  await renderSummary(lng, {offer: {...offer, durationMinutes, cost}, visitDate, paymentMethod: "GOTOWKA"});
  const translation = lng === "pl" ? pl : en;
  const summary = within(screen.getByRole("region", {name: translation.orders.summary.title}));
  expect(summary.getByText(offer.kind)).toBeVisible();
  expect(summary.getByText(date)).toHaveAttribute("datetime", visitDate.slice(0, 10));
  expect(summary.getByText(translation.orders.paymentCash)).toBeVisible();
  expect(summary.getByText(price)).toBeVisible();
  expect(summary.getByText('(' + durationMinutes + ' min)')).toBeVisible();
  const [start, end] = range.split("–");
  expect(summary.getByText(start).parentElement).toHaveTextContent(range);
  expect(summary.getByText(start)).toHaveAttribute("datetime", visitDate);
  expect(summary.getByText(end).getAttribute("datetime").slice(11, 16)).toBe(end);
});

it.each([
  { offer: undefined },
  { offer: {...offer, durationMinutes: null} },
  { offer: {...offer, cost: null} },
  { visitDate: undefined },
  { visitDate: "2030-09-31T12:00:00" },
])("omits a summary when the input is incomplete or invalid: %j", async override => {
  await renderSummary("en", {offer, visitDate: "2030-09-04T12:00:00", ...override});
  expect(screen.queryByRole("region")).toBeNull();
});

it("omits the payment row when no payment method is selected", async () => {
  await renderSummary("en", {offer, visitDate: "2030-09-04T12:00:00"});
  expect(screen.getByRole("region")).toBeVisible();
  expect(screen.queryByText(en.orders.paymentMethod)).toBeNull();
});
