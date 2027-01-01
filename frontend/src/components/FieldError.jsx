import { useTranslation } from "react-i18next";

/** Show one translated validation error or a server message for the associated field. */
export default function FieldError({ id, error }) {
  const { t } = useTranslation();

  if (!error) {
    return null;
  }

  return (
    <span id={id} className="invalid-feedback d-block" role="alert">
      {typeof error === "string" ? error : t(error.key, error)}
    </span>
  );
}
