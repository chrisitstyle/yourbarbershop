import { useRef, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { Button, Modal, Spinner } from "react-bootstrap";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { sendAdminEmail } from "../api/emailService";
import { MAX_EMAIL_MESSAGE_LENGTH } from "../utils/emailMessageConstraints";
import {
  hasHeaderControls,
  validateEmailMessage,
  validateEmailRecipient,
  validateEmailSubject,
} from "../utils/emailMessageValidation";
import FieldError from "./FieldError";
import FormInput from "./FormInput";
import "./styles/EmailMessageModal.css";

/** Translate public response shapes without displaying transport diagnostics. */
function resolveEmailSubmissionErrors(error) {
  const status = error.response?.status ?? error.status;
  const data = error.response?.data ?? error.data;

  if (status === 400 && data?.status === "BAD_REQUEST" && data.timestamp) {
    return { to: { key: "admin.emailModal.blocked" } };
  }

  if (status === 400 && data && typeof data === "object") {
    const errors = {};

    for (const field of ["to", "subject", "message"]) {
      if (typeof data[field] === "string") {
        errors[field] = { key: "admin.emailModal.invalidField" };
      }
    }

    if (Object.keys(errors).length) {
      return errors;
    }
  }

  if (status === 401 || status === 403) {
    return { form: status === 401 ? "admin.emailModal.unauthorized" : "admin.emailModal.forbidden" };
  }
  return { form: !status || status === 502 ? "admin.emailModal.uncertain" : "admin.messages.emailSentError" };
}

/** Own a single recipient's draft until successful submission or explicit dismissal. */
export default function EmailMessageModal({ recipientEmail, onClose }) {
  const { t } = useTranslation();
  const [subject, setSubject] = useState("");
  const [message, setMessage] = useState("");
  const [errors, setErrors] = useState({});

  const isSendingRef = useRef(false);
  const subjectInputRef = useRef(null);

  const recipientError = validateEmailRecipient(recipientEmail) ?? errors.to;

  const { mutate, isPending } = useMutation({
    mutationFn: sendAdminEmail,
    retry: false,
    networkMode: "always",
  });

  function handleClose() {
    if (!isSendingRef.current) {
      onClose();
    }
  }

  function handleSubmit(event) {
    event.preventDefault();

    if (isSendingRef.current || recipientError) {
      return;
    }

    // A rejected paste leaves the previous subject in the input until the user edits it.
    const subjectError = errors.subject ?? validateEmailSubject(subject);
    const messageError = errors.message ?? validateEmailMessage(message);

    if (subjectError || messageError) {
      setErrors({ ...errors, subject: subjectError, message: messageError });
      event.currentTarget.elements.namedItem(subjectError ? "subject" : "message").focus();
      return;
    }

    // Guard a second submit in the same render before isPending disables the controls.
    isSendingRef.current = true;

    mutate({ to: recipientEmail, subject, message }, {
      onSuccess: () => {
        toast.success(t("admin.messages.emailSentSuccess"));
        onClose();
      },
      onError: (error) => {
        setErrors(resolveEmailSubmissionErrors(error));
        isSendingRef.current = false;
      },
    });
  }

  function handleSubjectPaste(event) {
    if (hasHeaderControls(event.clipboardData.getData("text"))) {
      event.preventDefault();
      setErrors({ ...errors, subject: { key: "admin.emailModal.invalidSubject" } });
    }
  }

  return (
    <Modal
      show
      centered
      restoreFocus
      onEntered={() => subjectInputRef.current?.focus()}
      onHide={handleClose}
      backdrop={isPending ? "static" : true}
      keyboard={!isPending}
      aria-labelledby="email-modal-title"
      dialogClassName="email-message-dialog"
      contentClassName="border-0"
    >
      <Modal.Header closeButton={!isPending} closeLabel={t("common.close")}>
        <Modal.Title id="email-modal-title">{t("admin.emailModal.title")}</Modal.Title>
      </Modal.Header>
      <form noValidate onSubmit={handleSubmit} aria-busy={isPending}>
        <Modal.Body>
          <div>
            <label className="form-label" htmlFor="formEmailTo">{t("admin.emailModal.to")}</label>
            <FormInput
              id="formEmailTo"
              name="to"
              type="text"
              value={recipientEmail}
              readOnly
              title={t("admin.emailModal.recipientTooltip")}
              className="bg-body-secondary"
              error={recipientError}
            />
          </div>
          <div className="mt-3">
            <label className="form-label" htmlFor="formEmailSubject">
              {t("admin.emailModal.subject")} <span className="text-danger" aria-hidden="true">*</span>
            </label>
            <FormInput
              ref={subjectInputRef}
              id="formEmailSubject"
              name="subject"
              required
              readOnly={isPending}
              placeholder={t("admin.emailModal.subjectPlaceholder")}
              value={subject}
              onPaste={handleSubjectPaste}
              onChange={(event) => {
                const value = event.target.value;
                setSubject(value);
                if (errors.subject) {
                  setErrors({ ...errors, subject: validateEmailSubject(value) });
                }
              }}
              error={errors.subject}
            />
          </div>
          <div className="mt-3">
            <label className="form-label" htmlFor="formEmailMessage">
              {t("admin.emailModal.message")} <span className="text-danger" aria-hidden="true">*</span>
            </label>
            <textarea
              id="formEmailMessage"
              name="message"
              className={errors.message ? "form-control is-invalid" : "form-control"}
              placeholder={t("admin.emailModal.messagePlaceholder")}
              rows={6}
              value={message}
              required
              readOnly={isPending}
              aria-invalid={Boolean(errors.message)}
              aria-describedby={errors.message ? "email-limit email-message-error" : "email-limit"}
              onChange={(event) => {
                const value = event.target.value;
                setMessage(value);
                if (errors.message) {
                  setErrors({ ...errors, message: validateEmailMessage(value) });
                }
              }}
            />
            <FieldError id="email-message-error" error={errors.message} />
            <div className="form-text" id="email-limit">
              {t("admin.emailModal.maxChars", { max: MAX_EMAIL_MESSAGE_LENGTH })}
            </div>
          </div>
          {errors.form && (
            <div role="alert" className="alert alert-warning mt-3 mb-0">{t(errors.form)}</div>
          )}
        </Modal.Body>
        <Modal.Footer>
          <Button variant="secondary" type="button" onClick={handleClose} disabled={isPending}>
            {t("common.close")}
          </Button>
          <Button type="submit" disabled={isPending || Boolean(recipientError)}>
            {isPending && <Spinner size="sm" className="me-2" aria-hidden="true" />}
            <span role="status">{t(isPending ? "admin.emailModal.sending" : "admin.emailModal.send")}</span>
          </Button>
        </Modal.Footer>
      </form>
    </Modal>
  );
}
