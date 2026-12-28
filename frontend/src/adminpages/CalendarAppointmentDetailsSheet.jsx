import { useEffect, useRef, useState } from "react";
import Modal from "react-bootstrap/Modal";
import CalendarReschedule from "./CalendarReschedule";
import Offcanvas from "react-bootstrap/Offcanvas";
import { CalendarClock, Contact, Copy, CreditCard, Mail, Phone, Scissors } from "lucide-react";
import { useTranslation } from "react-i18next";
import { toneForValue } from "./utils/adminTableHelpers.js";

const namespace = "admin.appointmentCalendar.";

function paymentBadgeClass(status) {
  const tone = toneForValue(status);
  return "calendar-sheet-meta-badge text-" + tone + "-emphasis bg-" + tone + "-subtle border-" + tone + "-subtle";
}

function ContactValue({ icon: Icon, label, value, href, onCopy, copyLabel, missing }) {
  return (
    <div className="calendar-sheet-contact">
      <Icon size={16} aria-hidden="true" />
      <div>
        <span className="calendar-sheet-label">{label}</span>
        {value && href ? <a href={href}>{value}</a> : <span>{value || missing}</span>}
      </div>
      {value && <button type="button" className="btn btn-sm btn-outline-secondary" aria-label={copyLabel}
        onClick={() => onCopy(value)}><Copy size={15} aria-hidden="true" /></button>}
    </div>
  );
}

function Details({ visit, t, locale }) {
  const label = (key, values) => t(namespace + key, values);
  const [feedback, setFeedback] = useState("");
  const timeout = useRef(null);
  useEffect(() => () => clearTimeout(timeout.current), []);
  const formatter = new Intl.DateTimeFormat(locale, { dateStyle: "long", timeStyle: "short", timeZone: "UTC", hourCycle: "h23" });
  const start = new Date(visit.start + "Z");
  const end = new Date(visit.end + "Z");
  const time = visit.start.slice(0, 10) === visit.end.slice(0, 10) ? visit.end.slice(11, 16) : formatter.format(end);
  const name = [visit.customer.firstName, visit.customer.lastName].filter(Boolean).join(" ");
  const phone = visit.customer.phone?.trim();
  const email = visit.customer.email?.trim();
  const dial = phone?.replace(/[^+0-9]/g, "");
  const payment = (value) => value ? t("enums." + value) : label("missing");
  const price = new Intl.NumberFormat(locale, { style: "currency", currency: visit.currency }).format(visit.bookedPrice);

  async function copy(value) {
    clearTimeout(timeout.current);
    try {
      await navigator.clipboard.writeText(value);
      setFeedback(label("copied"));
    } catch {
      setFeedback(label("copyFailed"));
    }
    timeout.current = setTimeout(() => setFeedback(""), 2400);
  }

  return <>
    <section className="calendar-sheet-section">
      <h3><Contact size={18} aria-hidden="true" /> {label("customer")}</h3>
      <p className="calendar-sheet-name">{name || label("missing")}</p>
      <p><span className="calendar-sheet-meta-badge text-secondary-emphasis bg-secondary-subtle border-secondary-subtle">{label(visit.customerType)}</span></p>
      <ContactValue icon={Mail} label={label("email")} value={email}
        href={email ? "mailto:" + encodeURIComponent(email).replace(/%40/g, "@") : null}
        onCopy={copy} copyLabel={label("copyEmail")} missing={label("missing")} />
      <ContactValue icon={Phone} label={label("phone")} value={phone}
        href={dial && /^\+?\d+$/.test(dial) ? "tel:" + dial : null}
        onCopy={copy} copyLabel={label("copyPhone")} missing={label("missing")} />
      <div className="calendar-sheet-feedback" role="status">{feedback}</div>
    </section>
    <section className="calendar-sheet-section">
      <h3><CalendarClock size={18} aria-hidden="true" /> {label("appointment")}</h3>
      <p>{formatter.format(start)} – {time}</p>
      <span className={"calendar-sheet-status appointment-calendar-status-" + visit.appointmentStatus}>
        {label(visit.appointmentStatus)}
      </span>
    </section>
    <section className="calendar-sheet-section">
      <h3><Scissors size={18} aria-hidden="true" /> {label("serviceName")}</h3>
      <p className="calendar-sheet-name">{visit.serviceName}</p>
      <dl>
        <div><dt>{label("duration")}</dt><dd>{label("minutes", { count: visit.durationMinutes })}</dd></div>
        <div><dt>{label(visit.appointmentStatus === "ANULOWANE" ? "historicalBuffer" : "buffer")}</dt>
          <dd>{label("minutes", { count: visit.bufferMinutes })}</dd></div>
        <div><dt>{label("bookedPrice")}</dt><dd>{price}</dd></div>
      </dl>
    </section>
    <section className="calendar-sheet-section">
      <h3><CreditCard size={18} aria-hidden="true" /> {label("payment")}</h3>
      <dl>
        <div><dt>{label("paymentMethod")}</dt><dd>{payment(visit.paymentMethod)}</dd></div>
        <div>
          <dt>{label("paymentStatus")}</dt>
          <dd>{visit.paymentStatus ? (
            <span className={paymentBadgeClass(visit.paymentStatus)}>{payment(visit.paymentStatus)}</span>
          ) : label("missing")}</dd>
        </div>
      </dl>
    </section>
  </>;
}

export default function CalendarAppointmentDetailsSheet({ show, query, onHide, onExited, locale, online, proposal, today, userId, onSuccess, onDenied }) {
  const { t } = useTranslation();
  const label = (key) => t(namespace + key);
  const [editing, setEditing] = useState(null);
  const [busy, setBusy] = useState(false);
  const back = useRef(null);
  const title = t("admin.move.title");
  const cancel = () => {
    if (busy) return;
    if (proposal || !editing) onHide();
    else {
      setEditing(null);
      requestAnimationFrame(() => back.current?.focus());
    }
  };
  const shared = { today, locale, userId, online, onSuccess, onDenied, onBusy: setBusy, onCancel: cancel,
    current: query.isError ? undefined : query.data, refresh: () => void query.refetch() };
  const notFound = query.error?.status === 404;
  if (proposal) return <Modal show={show} centered scrollable onHide={cancel} onExited={onExited}
    restoreFocus={false} aria-labelledby="calendar-confirm-title">
    <Modal.Header closeButton={!busy} closeLabel={label("closeDetails")}>
      <Modal.Title id="calendar-confirm-title" as="h2" className="fs-5">{title}</Modal.Title>
    </Modal.Header>
    <Modal.Body>
      {!query.data ? <div role="status">
        {label(notFound ? "detailsMissing" : !online ? "offline" : query.isError ? "detailsError" : "detailsLoading")}
        {online && query.isError && !notFound && <button type="button" className="btn btn-outline-secondary ms-2"
          onClick={() => void query.refetch()}>{label("retry")}</button>}
      </div>
        : <CalendarReschedule {...shared} initial={query.data} proposed={proposal.start} expectedVersion={proposal.version} />}
    </Modal.Body>
  </Modal>;
  return (
    <Offcanvas show={show} onHide={cancel} onExited={() => { setEditing(null); onExited(); }}
      placement="end" className="calendar-details-sheet" aria-labelledby="calendar-details-title" restoreFocus={false}>
      <Offcanvas.Header closeButton={!busy} closeLabel={label("closeDetails")}>
        <Offcanvas.Title as="h2" id="calendar-details-title">{editing ? title : label("details")}</Offcanvas.Title>
      </Offcanvas.Header>
      <Offcanvas.Body aria-busy={show && online && query.isPending}>
        {show && editing && <CalendarReschedule {...shared} initial={editing} />}
        {show && !editing && (notFound
          ? <p role="status">{label("detailsMissing")}</p>
          : online && query.isPending
            ? <div className="calendar-details-skeleton" role="status">
                <span className="visually-hidden">{label("detailsLoading")}</span>
                {[1, 2, 3].map((item) => <div key={item} aria-hidden="true"><i /><i /><i /></div>)}
              </div>
            : <>
                {!online && <p role="status">{label("offline")}</p>}
                {online && query.isError && <div role="alert" className="calendar-sheet-error">
                  {label("detailsError")}{" "}
                  <button type="button" className="btn btn-sm btn-outline-secondary"
                    onClick={() => void query.refetch()}>{label("retry")}</button>
                </div>}
                {query.data && <Details key={query.data.id} visit={query.data} t={t} locale={locale} />}
                {query.data?.canReschedule && <button type="button" className="btn calendar-create-primary mt-3"
                  disabled={!online || query.isError} ref={back} onClick={() => setEditing(query.data)}>
                  <CalendarClock size={17} aria-hidden="true" />{title}
                </button>}
              </>)}
      </Offcanvas.Body>
    </Offcanvas>
  );
}
