import ContactFieldError from "./ContactFieldError";

/** Associate a controlled contact input with its inline error without truncating the value. */
export default function ContactInput({ id, error, value, ...props }) {
  const errorId = `${id}-error`;

  return (
    <>
      <input
        {...props}
        id={id}
        value={value ?? ""}
        className={error ? "form-control is-invalid" : "form-control"}
        aria-invalid={Boolean(error)}
        aria-describedby={error ? errorId : undefined}
      />
      <ContactFieldError id={errorId} error={error} />
    </>
  );
}
