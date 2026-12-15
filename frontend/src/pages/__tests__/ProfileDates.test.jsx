import { fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { expect, it, vi } from "vitest";
import Profile from "../Profile";

vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key) => key }) }));
vi.mock("../../api/i18n", () => ({ default: { language: "pl" } }));
vi.mock("../../hooks/useUserDetails", () => ({
  default: () => ({
    userDetails: {
      userOrders: [
        { idOrder: 1, visitDate: "2026-03-08T02:30:00", offer: { kind: "First" } },
        { idOrder: 2, visitDate: "2026-03-08T03:00:00", offer: { kind: "Second" } },
      ],
    },
  }),
}));

it("filters by the original local appointment and displays the same hour", () => {
  render(<MemoryRouter><Profile /></MemoryRouter>);
  expect(screen.getByText("Second")).toBeVisible();
  fireEvent.change(screen.getByRole("textbox"), { target: { value: "2026-03-08T02:30" } });
  expect(screen.getByText("First")).toBeVisible();
  expect(screen.getByText(/02:30/)).toBeVisible();
  expect(screen.queryByText("Second")).toBeNull();
});
