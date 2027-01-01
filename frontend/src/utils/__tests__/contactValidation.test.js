import { expect, it } from "vitest";
import { exceedsCodePointLimit, getCodePointLength } from "../textValidation";
import {
  validateEmailLength,
  validateGuestContactLengths,
} from "../contactValidation";

it.each([null, undefined, ""])("leaves optionality to the form for %s", (value) => {
  expect(getCodePointLength(value)).toBe(0);
  expect(validateEmailLength(value)).toBeNull();
  expect(validateGuestContactLengths(value)).toEqual({});
  expect(validateGuestContactLengths({ email: value })).toEqual({});
});

it.each([45, 46, 199, 200, 201, 253, 254, 255])("checks an address of length %i", (length) => {
  const domain = length < 100 ? "example.com" : ("b".repeat(60) + ".").repeat(3) + "example.com";
  const email = "a".repeat(length - domain.length - 1) + "@" + domain;
  const error = length > 254 ? { key: "validation.emailTooLong", max: 254 } : null;
  expect(validateEmailLength(email)).toEqual(error);
  expect(validateGuestContactLengths({ email })).toEqual(error ? { email: error } : {});
});

it.each([44, 45, 46])("checks guest fields independently at %i code points", (length) => {
  const value = "😀".repeat(length);
  const errors = validateGuestContactLengths({ firstName: value, lastName: value, phone: value });
  expect(errors).toEqual(length <= 45 ? {} : {
    firstName: { key: "validation.firstNameTooLong", max: 45 },
    lastName: { key: "validation.lastNameTooLong", max: 45 },
    phone: { key: "validation.phoneTooLong", max: 45 },
  });
});

it("counts code points without normalization or enforcing an email format", () => {
  expect(getCodePointLength("ą".repeat(44) + "😀")).toBe(45);
  expect(exceedsCodePointLimit("a\u0301", 1)).toBe(true);
  expect(validateEmailLength("😀".repeat(254))).toBeNull();
  expect(validateEmailLength("😀".repeat(255))).toHaveProperty("max", 254);
});
