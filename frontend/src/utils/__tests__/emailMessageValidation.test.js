import { describe, expect, it } from "vitest";
import {
  validateEmailMessage,
  validateEmailRecipient,
  validateEmailSubject,
} from "../emailMessageValidation";

describe("administrator email validation", () => {
  it.each([-1, 0, 1])("counts Unicode code points at each limit, offset %i", (offset) => {
    const domain = "@example.com";
    const recipient = "ą".repeat(253 + offset - domain.length) + "😀" + domain;
    const subject = "ł".repeat(119 + offset) + "😀";
    const message = "ż".repeat(1198 + offset) + "\n😀";

    expect(Boolean(validateEmailRecipient(recipient))).toBe(offset > 0);
    expect(Boolean(validateEmailSubject(subject))).toBe(offset > 0);
    expect(Boolean(validateEmailMessage(message))).toBe(offset > 0);
  });

  it.each([undefined, null, "", " \t "])("rejects empty fields (%s)", (value) => {
    expect(validateEmailRecipient(value)).toBeTruthy();
    expect(validateEmailSubject(value)).toBeTruthy();
    expect(validateEmailMessage(value)).toBeTruthy();
  });

  it.each(["\r", "\n", "\0"])("rejects header controls (%j)", (control) => {
    expect(validateEmailRecipient("a" + control + "@example.org")).toBeTruthy();
    expect(validateEmailSubject("A" + control + "B")).toBeTruthy();
  });

  it.each(['"Anna Maria"@example.org', '"a@b"@example.org', 'a."b c"@example.org'])(
    "leaves quoted local parts to server validation (%s)",
    (recipient) => {
      expect(validateEmailRecipient(recipient)).toBeNull();
    },
  );

  it.each(["missing", "a@b,c@d", "a@b;c@d", "a@b c@d", '"a,b"@example.org', '"a;b"@example.org'])("rejects %s", (recipient) => {
    expect(validateEmailRecipient(recipient)).toBeTruthy();
  });
});
