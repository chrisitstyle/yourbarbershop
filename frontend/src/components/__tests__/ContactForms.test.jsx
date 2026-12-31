import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { beforeEach, expect, it, vi } from "vitest";
import AddUser from "../../adminpages/AddUser";
import EditGuestOrder from "../../adminpages/EditGuestOrder";
import EditUser from "../../adminpages/EditUser";
import { requestEmailLoginCode } from "../../api/authService";
import { updateGuestOrder } from "../../api/guestOrderService";
import { updateUser, userForgotPasswordRequest } from "../../api/userService";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import { AuthContext } from "../../auth/AuthContextValue";
import { QueryWrapper } from "../../hooks/__tests__/wrapper";
import ForgotPassword from "../../pages/ForgotPassword";
import Login from "../../pages/Login";
import Register from "../../pages/Register";

vi.mock("react-google-recaptcha", () => ({
  default: ({ onChange }) => <button type="button" onClick={() => onChange("token")}>CAPTCHA</button>,
}));
vi.mock("../../api/userService", () => ({ updateUser: vi.fn(), userForgotPasswordRequest: vi.fn() }));
vi.mock("../../api/guestOrderService", () => ({ updateGuestOrder: vi.fn() }));
vi.mock("../../api/authService", () => ({ requestEmailLoginCode: vi.fn() }));
vi.mock("../../hooks/useOffers", () => ({ default: () => ({ offers: [] }) }));
vi.mock("../../hooks/useGuestOrder", () => ({
  default: (_, guestOrderData) => ({ data: guestOrderData }),
}));

const login = vi.fn();
const register = vi.fn();
const addUser = vi.fn();
const validEmail = "a".repeat(59) + "@" + ("b".repeat(60) + ".").repeat(3) + "example.com";
const oversizedEmail = "a" + validEmail;

beforeEach(() => vi.clearAllMocks());

async function renderForm(Form, language, guestEmail = null) {
  const i18n = createInstance();
  await i18n.init({ lng: language, resources: { en: { translation: en }, pl: { translation: pl } } });
  const userData = { idUser: 1, firstname: "Jan", lastname: "Nowak", email: "jan@example.com", role: "USER" };
  const guestOrderData = {
    ...userData, email: guestEmail, phonenumber: "123456789", idGuestOrder: 1,
    visitDate: "2099-01-02T10:00:00", version: 3, orderStatus: "NOWE",
  };
  render(
    <I18nextProvider i18n={i18n}>
      <MemoryRouter initialEntries={[{ pathname: "/1", state: { userData, guestOrderData } }]}>
        <QueryWrapper>
          <AuthContext.Provider value={{ login, register }}>
            <Routes>
              <Route path="/:id" element={<Form onSubmit={addUser} />} />
            </Routes>
          </AuthContext.Provider>
        </QueryWrapper>
      </MemoryRouter>
    </I18nextProvider>,
  );
  return userEvent.setup();
}

it.each([
  [Register, register, "pl"],
  [Login, login, "en"],
  [ForgotPassword, userForgotPasswordRequest, "pl"],
  [AddUser, addUser, "en"],
  [EditUser, updateUser, "pl"],
  [EditGuestOrder, updateGuestOrder, "en"],
])("guards %s against oversized pasted email", async (Form, submit, language) => {
  const actor = await renderForm(Form, language);
  const captcha = screen.queryByText("CAPTCHA");
  if (captcha) {
    await actor.click(captcha);
  }

  const field = document.querySelector('input[type="email"]');
  await actor.clear(field);
  await actor.paste(oversizedEmail);
  expect(field).toHaveValue(oversizedEmail);
  expect(field).toHaveAccessibleDescription(language === "pl"
    ? "Adres e-mail przekracza limit 254 znaków."
    : "Email address exceeds the 254-character limit.");
  expect(screen.getAllByRole("alert")).toHaveLength(1);
  const button = field.form.querySelector('[type="submit"]');
  expect(button).toBeDisabled();
  fireEvent.submit(field.form);
  expect(submit).not.toHaveBeenCalled();

  fireEvent.change(field, { target: { value: validEmail } });
  expect(screen.queryByRole("alert")).toBeNull();
  expect(field).not.toHaveAttribute("aria-describedby");
  expect(button).toBeEnabled();
});

it("keeps the email and checks its length when switching from password to OTP", async () => {
  const actor = await renderForm(Login, "en");
  fireEvent.change(document.getElementById("login"), { target: { value: oversizedEmail } });
  await actor.click(screen.getByText(en.auth.loginWithEmailCode));
  const field = document.getElementById("emailCodeLoginEmail");
  expect(field).toHaveValue(oversizedEmail);
  expect(field).toHaveAttribute("aria-invalid", "true");
  fireEvent.submit(field.form);
  expect(requestEmailLoginCode).not.toHaveBeenCalled();

  fireEvent.change(field, { target: { value: validEmail } });
  fireEvent.submit(field.form);
  await waitFor(() => expect(requestEmailLoginCode).toHaveBeenCalledWith(validEmail));
  expect(await screen.findByText(validEmail)).toBeVisible();
  expect(document.querySelector('input[maxlength="6"]')).toBeRequired();
});

it.each([null, "existing@example.com"])("preserves email optionality when editing %s", async (address) => {
  await renderForm(EditGuestOrder, "pl", address);
  const field = document.getElementById("ego-email");
  expect(field.required).toBe(Boolean(address));
  expect(field).toHaveValue(address ?? "");
  const phone = document.getElementById("ego-phone");
  fireEvent.change(phone, { target: { value: "1".repeat(46) } });
  fireEvent.submit(field.form);
  expect(updateGuestOrder).not.toHaveBeenCalled();
  expect(phone).toHaveAccessibleDescription("Numer telefonu przekracza limit 45 znaków.");
  expect(field).toHaveValue(address ?? "");
});
