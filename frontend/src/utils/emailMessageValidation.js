import { validateEmailLength } from "./contactValidation";
import { MAX_EMAIL_MESSAGE_LENGTH, MAX_EMAIL_SUBJECT_LENGTH } from "./emailMessageConstraints";
import { exceedsCodePointLimit } from "./textValidation";

/** Detect header controls before a single-line input can silently strip pasted line breaks. */
export function hasHeaderControls(value) {
  return value.includes("\r") || value.includes("\n") || value.includes("\0");
}

/** Reject obvious address errors. The server checks the full syntax and blocked domains. */
export function validateEmailRecipient(recipientEmail) {
  if (!recipientEmail?.trim() || hasHeaderControls(recipientEmail) || /[,;]/.test(recipientEmail)) {
    return { key: "admin.emailModal.invalidRecipient" };
  }

  // Quoted local parts can contain spaces and @. Leave their full syntax to the server.
  const separatorIndex = recipientEmail.lastIndexOf("@");
  const localPart = recipientEmail.slice(0, separatorIndex);
  const domain = recipientEmail.slice(separatorIndex + 1);

  if (
    separatorIndex < 1 ||
    !domain ||
    /\s/.test(domain) ||
    (!localPart.includes('"') && /[\s@]/.test(localPart))
  ) {
    return { key: "admin.emailModal.invalidRecipient" };
  }

  return validateEmailLength(recipientEmail);
}

/** Validate the unmodified subject in Unicode code points. */
export function validateEmailSubject(subject) {
  if (!subject?.trim()) {
    return { key: "admin.emailModal.required" };
  }
  if (hasHeaderControls(subject)) {
    return { key: "admin.emailModal.invalidSubject" };
  }
  if (exceedsCodePointLimit(subject, MAX_EMAIL_SUBJECT_LENGTH)) {
    return { key: "admin.emailModal.tooLong", max: MAX_EMAIL_SUBJECT_LENGTH };
  }
  return null;
}

/** Preserve line breaks and whitespace when measuring the plain-text body. */
export function validateEmailMessage(message) {
  if (!message?.trim()) {
    return { key: "admin.emailModal.required" };
  }
  if (exceedsCodePointLimit(message, MAX_EMAIL_MESSAGE_LENGTH)) {
    return { key: "admin.emailModal.tooLong", max: MAX_EMAIL_MESSAGE_LENGTH };
  }
  return null;
}
