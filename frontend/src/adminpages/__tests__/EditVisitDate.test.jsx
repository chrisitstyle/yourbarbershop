import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { expect, it, vi } from "vitest";
import { QueryWrapper } from "../../hooks/__tests__/wrapper";
import { updateOrder } from "../../api/orderService";
import { updateGuestOrder } from "../../api/guestOrderService";
import EditOrder from "../EditOrder";
import EditGuestOrder from "../EditGuestOrder";

const order = {
  orderStatus: "NOWE",
  visitDate: "2020-03-08T15:30:00",
  offer: { idOffer: 3, kind: "Haircut", cost: 50, totalMinutes: 45 },
};

vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key) => key }) }));
vi.mock("../../hooks/useOffers", () => ({ default: () => ({ offers: [order.offer] }) }));
vi.mock("../../hooks/useOrder", () => ({ default: () => ({ data: order }) }));
vi.mock("../../hooks/useGuestOrder", () => ({ default: () => ({ data: order }) }));
vi.mock("../../api/orderService", () => ({ updateOrder: vi.fn() }));
vi.mock("../../api/guestOrderService", () => ({ updateGuestOrder: vi.fn() }));

it.each([
  ["order", EditOrder, updateOrder, "select"],
  ["guest order", EditGuestOrder, updateGuestOrder, "ego-"],
])("retains a historical %s visit when saving administrative edits", async (_, Form, update, prefix) => {
  render(
    <QueryWrapper>
      <MemoryRouter initialEntries={["/edit/7"]}>
        <Routes>
          <Route path="/edit/:id" element={<Form />} />
        </Routes>
      </MemoryRouter>
    </QueryWrapper>,
  );
  const date = document.getElementById(prefix + "date");
  expect(screen.getByText(/Haircut.*45 min/)).toBeInTheDocument();
  expect(date).toHaveValue("2020-03-08");
  expect(date).not.toHaveAttribute("min");
  expect(document.getElementById(prefix + "hour")).toHaveValue("15");
  expect(document.getElementById(prefix + "minute")).toHaveValue("30");
  fireEvent.submit(date.form);
  await waitFor(() => expect(update).toHaveBeenCalledWith(
    7, expect.objectContaining({ visitDate: order.visitDate }),
  ));
});
