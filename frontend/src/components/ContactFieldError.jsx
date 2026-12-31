import { useTranslation } from "react-i18next";

/** Translate one field error in the current language and expose it to assistive technology. */
export default function ContactFieldError({ id, error }) {
  const { t } = useTranslation();

  if (!error) {
    return null;
  }

  return (
    <span id={id} className="invalid-feedback d-block" role="alert">
      {t(error.key, { max: error.max })}
    </span>
  );
}
