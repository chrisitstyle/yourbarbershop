import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { MemoryRouter } from "react-router-dom";
import { expect, it, vi } from "vitest";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import { AuthContext } from "../../auth/AuthContextValue";
import { QueryWrapper } from "../../hooks/__tests__/wrapper";
import RegisterOrderLoggedForm from "../RegisterOrderLoggedForm";
import RegisterOrderWithoutAccForm from "../RegisterOrderWithoutAccForm";
import StatusBadge from "../common/StatusBadge";

vi.mock("../../api/paymentService", () => ({ getCheckoutHold: async () => ({ seconds: 75, serverTime: "2026-01-16T12:00:00Z" }) }));

vi.mock("../../hooks/useOffers", () => ({ default: () => ({ offers: [] }) }));

it.each([
  ["pl", pl, RegisterOrderLoggedForm],
  ["en", en, RegisterOrderLoggedForm],
  ["pl", pl, RegisterOrderWithoutAccForm],
  ["en", en, RegisterOrderWithoutAccForm],
])("allows selecting BLIK in the booking form (%s)", async (lng, translation, Form) => {
  const i18n = createInstance();
  await i18n.init({ lng, resources: { [lng]: { translation } } });
  render(
    <I18nextProvider i18n={i18n}>
      <MemoryRouter>
        <QueryWrapper>
          <AuthContext.Provider value={{ user: null }}>
            <Form />
            <StatusBadge value="BLIK_ONLINE" />
          </AuthContext.Provider>
        </QueryWrapper>
      </MemoryRouter>
    </I18nextProvider>,
  );
  const select = screen.getByRole("combobox", { name: translation.orders.paymentMethod });
  expect(within(select).getAllByRole("option")).toHaveLength(4);
  const blik = within(select).getByRole("option", { name: "BLIK" });
  await waitFor(() => expect(blik).toBeEnabled());
  await userEvent.selectOptions(select, blik);
  expect(select).toHaveValue("BLIK_ONLINE");
  const notice = i18n.t("payment.holdNotice", { time: "01:15" });
  expect(await screen.findByText(notice)).toBeVisible();
  await userEvent.selectOptions(select, "KARTA_ONLINE");
  expect(screen.getByText(notice)).toBeVisible();
  for (const method of ["KARTA_NA_MIEJSCU", "GOTOWKA"]) {
    await userEvent.selectOptions(select, method);
    expect(screen.queryByText(notice)).toBeNull();
  }
  expect(screen.getByText("BLIK", { selector: "span" })).toBeVisible();
});
