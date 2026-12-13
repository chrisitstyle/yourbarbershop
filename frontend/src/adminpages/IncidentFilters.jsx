import { useState } from "react";
import { useTranslation } from "react-i18next";

const options = {
  paymentMethod: ["KARTA_ONLINE", "BLIK_ONLINE"],
  reservationType: ["ORDER", "GUEST_ORDER"],
  handlingStatus: ["AWAITING_DECISION", "INITIATED", "PROCESSING", "RESOLVED", "NEEDS_REVIEW"],
};

export default function IncidentFilters({ kind, onApply }) {
  const { t } = useTranslation();
  const [values, setValues] = useState({});
  const change = (field, value) => setValues({ ...values, [field]: value });
  const fields = kind === "late" ? Object.keys(options) : ["paymentMethod"];
  return (
    <form className="d-flex flex-wrap gap-2 align-items-end mb-3" onSubmit={(event) => {
      event.preventDefault();
      onApply(values);
    }}>
      {fields.map((field) => (
        <label key={field}>{t("admin.incidents.fields." + field)}
          <select className="form-select" value={values[field] ?? ""}
            onChange={(event) => change(field, event.target.value)}>
            <option value="">{t("admin.incidents.all")}</option>
            {options[field].map((value) => <option key={value} value={value}>{t("enums." + value)}</option>)}
          </select>
        </label>
      ))}
      <label>{t("admin.incidents.fields.reservationId")}
        <input className="form-control" inputMode="numeric" pattern="[1-9][0-9]*"
          value={values.reservationId ?? ""} onChange={(event) => change("reservationId", event.target.value)} />
      </label>
      <button className="btn btn-primary">{t("admin.incidents.apply")}</button>
      <button type="button" className="btn btn-outline-secondary" onClick={() => {
        setValues({});
        onApply({});
      }}>{t("admin.incidents.reset")}</button>
    </form>
  );
}
