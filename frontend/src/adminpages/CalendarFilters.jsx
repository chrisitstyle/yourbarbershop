import { memo, useEffect, useRef, useState } from "react";
import { ListFilter, RotateCcw, Search } from "lucide-react";
import { useTranslation } from "react-i18next";

const namespace = "admin.appointmentCalendar.";
const appointmentStatuses = ["NOWE", "ZREALIZOWANE", "ANULOWANE"];
const paymentStatuses = ["NIE_WYMAGANA", "OCZEKUJE_NA_PLATNOSC", "OPLACONA", "NIEUDANA", "WYGASLA", "ZWROCONA", "MISSING"];
const paymentMethods = ["GOTOWKA", "KARTA_ONLINE", "KARTA_NA_MIEJSCU", "BLIK_ONLINE", "MISSING"];

export default memo(function CalendarFilters({ criteria, serviceNames, onApply, locale }) {
  const { t } = useTranslation();
  const [text, setText] = useState(criteria.query ?? "");
  const [expanded, setExpanded] = useState(false);
  const debounce = useRef(null);
  const label = (name) => t(namespace + name);
  const active = Object.values(criteria).filter(Boolean).length;
  const services = [...new Set([...(serviceNames ?? []), ...(criteria.serviceName ? [criteria.serviceName] : [])])]
    .sort(new Intl.Collator(locale).compare);
  useEffect(() => () => clearTimeout(debounce.current), []);

  function changeSearch(value) {
    setText(value);
    clearTimeout(debounce.current);
    debounce.current = setTimeout(() => onApply({ query: value.trim() }), 300);
  }

  function reset() {
    clearTimeout(debounce.current);
    setText("");
    onApply(null);
  }

  function select(name, options, optionLabel) {
    return <label>
      <span>{label(name)}</span>
      <select className="form-select form-select-sm" value={criteria[name] ?? ""}
        onChange={(event) => onApply({ [name]: event.target.value })}>
        <option value="">{label("all")}</option>
        {options.map((option) => <option key={option} value={option}>{optionLabel(option)}</option>)}
      </select>
    </label>;
  }
  const paymentLabel = (option) => option === "MISSING" ? label("missing") : t("enums." + option);

  return (
    <div className="appointment-calendar-filters">
      <div className="appointment-calendar-filter-bar">
        <label className="appointment-calendar-search">
          <Search size={16} aria-hidden="true" />
          <span className="visually-hidden">{label("searchCustomer")}</span>
          <input type="search" autoComplete="off" maxLength={128} value={text}
            placeholder={label("searchPlaceholder")} onChange={(event) => changeSearch(event.target.value)} />
        </label>
        <button type="button" className="btn btn-outline-secondary appointment-calendar-filter-toggle" aria-expanded={expanded}
          aria-controls="appointment-calendar-filter-fields" onClick={() => setExpanded(!expanded)}>
          <ListFilter size={16} aria-hidden="true" /> {label("filters")}
          {active > 0 && <span className="appointment-calendar-list-count"
            aria-label={t(namespace + "activeFilters", { count: active })}>{active}</span>}
        </button>
        {(active > 0 || text.length > 0) && <button type="button" className="btn btn-outline-secondary appointment-calendar-filter-reset" aria-label={label("resetFilters")} onClick={reset}>
          <RotateCcw size={15} aria-hidden="true" /> <span>{label("resetFilters")}</span>
        </button>}
      </div>
      <div id="appointment-calendar-filter-fields" className="appointment-calendar-filter-fields" hidden={!expanded}>
        {select("appointmentStatus", appointmentStatuses.filter((status) => status !== "ANULOWANE" || criteria.includeCancelled), label)}
        {select("paymentStatus", paymentStatuses, paymentLabel)}
        {select("paymentMethod", paymentMethods, paymentLabel)}
        {select("serviceName", services, (service) => service)}
        <label className="appointment-calendar-cancelled-toggle">
          <input type="checkbox" className="form-check-input" checked={Boolean(criteria.includeCancelled)}
            onChange={(event) => onApply({ includeCancelled: event.target.checked,
              ...(!event.target.checked && criteria.appointmentStatus === "ANULOWANE" ? { appointmentStatus: "" } : {}) })} />
          {label("includeCancelled")}
        </label>
      </div>
    </div>
  );
});
