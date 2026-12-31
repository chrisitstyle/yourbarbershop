import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import ContactInput from "../ContactInput";

vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key) => key }),
}));

const error = { key: "validation.emailTooLong" };

it("keeps caller styles and descriptions while adding and clearing a local error", () => {
  const props = {
    id: "email",
    className: "custom form-control  compact",
    "aria-describedby": " hint\tpolicy hint ",
    "aria-invalid": "false",
    value: "guest@example.com",
    readOnly: true,
  };
  const { rerender } = render(<ContactInput {...props} />);
  const input = screen.getByRole("textbox");

  expect(input).toHaveClass("form-control custom compact", { exact: true });
  expect(input).toHaveAttribute("aria-describedby", "hint policy");
  expect(input).toHaveAttribute("aria-invalid", "false");

  rerender(<ContactInput {...props} error={error} />);
  expect(input).toHaveClass("form-control custom compact is-invalid", { exact: true });
  expect(input).toHaveAttribute("aria-describedby", "hint policy email-error");
  expect(input).toHaveAttribute("aria-invalid", "true");
  expect(screen.getByRole("alert")).toHaveAttribute("id", "email-error");

  rerender(<ContactInput {...props} />);
  expect(input).not.toHaveClass("is-invalid");
  expect(input).toHaveAttribute("aria-describedby", "hint policy");
  expect(input).toHaveAttribute("aria-invalid", "false");
  expect(input).toHaveValue(props.value);
  expect(input).toHaveAttribute("readonly");
  expect(screen.queryByRole("alert")).toBeNull();
});

it("does not duplicate an existing error reference or invalid class", () => {
  render(
    <ContactInput
      id="email"
      className="is-invalid"
      aria-describedby="hint email-error"
      error={error}
      readOnly
    />,
  );
  const input = screen.getByRole("textbox");
  expect(input).toHaveAttribute("aria-describedby", "hint email-error");
  expect(input).toHaveClass("form-control is-invalid", { exact: true });
});

it.each([true, "true", "grammar", "spelling"])("restores external aria-invalid=%s", (invalid) => {
  const { rerender } = render(<ContactInput id="name" aria-invalid={invalid} error={error} readOnly />);
  const input = screen.getByRole("textbox");
  expect(input).toHaveAttribute("aria-invalid", "true");

  rerender(<ContactInput id="name" aria-invalid={invalid} readOnly />);
  expect(input).toHaveAttribute("aria-invalid", String(invalid));
  expect(input).not.toHaveAttribute("aria-describedby");
});

it("omits empty descriptions and keeps the default styling", () => {
  render(<ContactInput id="phone" aria-describedby="   " aria-invalid="" readOnly />);
  const input = screen.getByRole("textbox");
  expect(input).not.toHaveAttribute("aria-describedby");
  expect(input).toHaveAttribute("aria-invalid", "false");
  expect(input).toHaveClass("form-control", { exact: true });
});
