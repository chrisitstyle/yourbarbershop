import ContactFieldError from "./ContactFieldError";

/** Preserve caller styles and descriptions. A local error takes precedence over aria-invalid. */
export default function ContactInput({
  id,
  error,
  value,
  className,
  "aria-describedby": describedBy,
  "aria-invalid": ariaInvalid,
  ...props
}) {
  const errorId = `${id}-error`;
  const inputClasses = new Set(["form-control", ...(className?.match(/\S+/g) ?? [])]);
  const descriptionIds = new Set(describedBy?.match(/\S+/g));

  if (error) {
    inputClasses.add("is-invalid");
    descriptionIds.add(errorId);
  }

  return (
    <>
      <input
        {...props}
        id={id}
        value={value ?? ""}
        className={[...inputClasses].join(" ")}
        aria-invalid={error ? true : ariaInvalid || false}
        aria-describedby={[...descriptionIds].join(" ") || undefined}
      />
      <ContactFieldError id={errorId} error={error} />
    </>
  );
}
