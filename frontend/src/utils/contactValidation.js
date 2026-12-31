import {
  MAX_EMAIL_LENGTH,
  MAX_GUEST_FIRST_NAME_LENGTH,
  MAX_GUEST_LAST_NAME_LENGTH,
  MAX_GUEST_PHONE_NUMBER_LENGTH,
} from "./contactConstraints";

/** Count Unicode code points without normalization. Missing values have zero length. */
export function getCodePointLength(value) {
  return Array.from(value ?? "").length;
}

/** Check the inclusive storage limit of the value prepared for submission. */
export function exceedsCodePointLimit(value, maxLength) {
  return getCodePointLength(value) > maxLength;
}

/** Return a translation descriptor, leaving required and format checks to the form. */
export function validateEmailLength(email) {
  return exceedsCodePointLimit(email, MAX_EMAIL_LENGTH)
    ? { key: "validation.emailTooLong", max: MAX_EMAIL_LENGTH }
    : null;
}

/** Return only length errors for the guest fields that exceed their respective limits. */
export function validateGuestContactLengths(contact) {
  const { firstName, lastName, phone, email } = contact ?? {};
  const errors = {};

  if (exceedsCodePointLimit(firstName, MAX_GUEST_FIRST_NAME_LENGTH)) {
    errors.firstName = { key: "validation.firstNameTooLong", max: MAX_GUEST_FIRST_NAME_LENGTH };
  }
  if (exceedsCodePointLimit(lastName, MAX_GUEST_LAST_NAME_LENGTH)) {
    errors.lastName = { key: "validation.lastNameTooLong", max: MAX_GUEST_LAST_NAME_LENGTH };
  }
  if (exceedsCodePointLimit(phone, MAX_GUEST_PHONE_NUMBER_LENGTH)) {
    errors.phone = { key: "validation.phoneTooLong", max: MAX_GUEST_PHONE_NUMBER_LENGTH };
  }

  const emailError = validateEmailLength(email);
  if (emailError) {
    errors.email = emailError;
  }

  return errors;
}
