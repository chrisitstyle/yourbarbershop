import { UserRound } from "lucide-react";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { appointmentAccessDenied, searchAppointmentCustomers } from "../api/adminAppointmentCreationService";

const prefix = "admin.appointmentCreation.";

export default function CalendarAppointmentCustomer({ type, selectType, customer, selectCustomer, guest, updateGuest, onDenied, disabled }) {
  const { t } = useTranslation();
  const label = (name) => t(prefix + name);
  const [text, setText] = useState("");
  const [result, setResult] = useState(null);
  const [revision, retry] = useState(0);
  const query = text.trim();
  const canSearch = type === "REGISTERED" && !customer && query.length >= 2 && !disabled;
  const current = result?.query === query && result.revision === revision ? result : null;

  useEffect(() => {
    if (!canSearch) return;
    const controller = new AbortController();
    const debounce = setTimeout(async () => {
      try {
        const customers = await searchAppointmentCustomers(query, controller.signal);
        if (!controller.signal.aborted) setResult({ query, revision, customers });
      } catch (error) {
        if (controller.signal.aborted) return;
        if (appointmentAccessDenied(error)) onDenied();
        else setResult({ query, revision, error: true });
      }
    }, 300);
    return () => {
      clearTimeout(debounce);
      controller.abort();
    };
  }, [canSearch, onDenied, query, revision]);

  return (
    <fieldset className="calendar-create-fields" disabled={disabled}>
      <legend><UserRound size={18} aria-hidden="true" />{label("customer")}</legend>
      <div className="calendar-create-radio">
        {["REGISTERED", "GUEST"].map((kind) => (
          <label key={kind}>
            <input type="radio" name="calendar-customer-type" className="form-check-input" checked={type === kind}
              onChange={() => { setText(""); selectType(kind); }} />
            {t("admin.appointmentCalendar." + kind)}
          </label>
        ))}
      </div>
      {type === "REGISTERED" ? (
        customer ? <div className="calendar-create-picked">
          <span><strong>{customer.displayName}</strong>{customer.maskedEmail && <small>{customer.maskedEmail}</small>}</span>
          <button type="button" className="btn btn-sm btn-outline-secondary" onClick={() => { setText(""); selectCustomer(null); }}>
            {label("changeCustomer")}
          </button>
        </div> : <>
          <label>{label("searchCustomer")}
            <input type="search" className="form-control" autoComplete="off" maxLength={128}
              value={text} onChange={(event) => setText(event.target.value)} />
          </label>
          {canSearch && <>
            <div role="status">{!current ? label("searching") : current.error ? label("searchError")
              : !current.customers.length ? label("noCustomers") : null}</div>
            {current?.error && <button type="button" className="btn btn-sm btn-outline-secondary" onClick={() => retry(revision + 1)}>
              {t("admin.appointmentCalendar.retry")}
            </button>}
            {current?.customers?.length > 0 && <ul className="calendar-create-matches">
              {current.customers.map((match) => <li key={match.id}>
                <button type="button" onClick={() => selectCustomer(match)}>
                  <strong>{match.displayName}</strong> {match.maskedEmail && <small>{match.maskedEmail}</small>}
                </button>
              </li>)}
            </ul>}
          </>}
        </>
      ) : <div className="calendar-create-contact">
        <label>{label("firstName")}
          <input required className="form-control" autoComplete="off" maxLength={45} value={guest.firstName}
            onChange={(event) => updateGuest({ firstName: event.target.value })} />
        </label>
        <label>{label("lastName")}
          <input required className="form-control" autoComplete="off" maxLength={45} value={guest.lastName}
            onChange={(event) => updateGuest({ lastName: event.target.value })} />
        </label>
        <label>{label("phone")}
          <input type="tel" required className="form-control" autoComplete="off" maxLength={45} value={guest.phone}
            onChange={(event) => updateGuest({ phone: event.target.value })} />
        </label>
        <label>{label("emailOptional")}
          <input type="email" className="form-control" autoComplete="off" maxLength={45} value={guest.email}
            onChange={(event) => updateGuest({ email: event.target.value })} />
        </label>
      </div>}
    </fieldset>
  );
}
