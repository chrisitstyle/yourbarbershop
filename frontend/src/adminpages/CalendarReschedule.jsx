import { useEffect, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { CalendarClock, CalendarDays, ArrowDown } from "lucide-react";
import { moveTimes } from "./utils/appointmentCalendar";
import { appointmentCalendarKey, liveRefresh } from "../hooks/appointmentCalendarQueries";
import { moveAvailability, reschedule } from "../api/appointmentRescheduleService";
import { appointmentAccessDenied } from "../api/adminAppointmentCreationService";
import "./styles/CalendarReschedule.css";

function TimeCard({ visit, start, title, locale }) {
  const { t } = useTranslation();
  const day = new Intl.DateTimeFormat(locale, { dateStyle: "full", timeZone: "UTC" })
    .format(new Date(start.slice(0, 10) + "T00:00:00Z"));
  const { end, until } = moveTimes(visit, start);
  return <section className="calendar-move-card">
    <h3><CalendarDays size={17} aria-hidden="true" /> {title}</h3>
    <div>{day}</div>
    <strong>{start.slice(11, 16)}–{end}</strong>
    {visit.bufferMinutes > 0 && <small>{t("admin.appointmentCreation.buffer", { count: visit.bufferMinutes, time: until })}</small>}
  </section>;
}

export default function CalendarReschedule({ initial, current, proposed, expectedVersion, today, online, locale, onCancel, onSuccess,
  onDenied, onBusy, refresh, userId }) {
  const { t } = useTranslation();
  const label = key => t("admin.move." + key);
  // A background refresh must never replace the version being confirmed.
  const [visit] = useState(initial);
  const [date, setDate] = useState((proposed || visit.start).slice(0, 10));
  const [time, setTime] = useState(proposed?.slice(11, 16) || "");
  const hasEmail = Boolean(visit.customer.email?.trim());
  const [notify, setNotify] = useState(hasEmail);
  const [error, setError] = useState("");
  const [pending, setPending] = useState(false);
  const request = useRef(null);
  const busy = useRef(false);
  const first = useRef(null);
  const nearest = useRef(null);
  const [finding, setFinding] = useState(false);
  const slots = useQuery({
    ...liveRefresh,
    queryKey: [...appointmentCalendarKey, "move", userId, visit.id, visit.version, date],
    queryFn: ({ signal }) => moveAvailability(visit.id, { date }, signal),
    enabled: online && date >= today, retry: false, gcTime: 0,
  });
  useEffect(() => {
    first.current?.focus();
    return () => nearest.current?.abort();
  }, []);
  useEffect(() => { if (appointmentAccessDenied(slots.error)) onDenied(); }, [slots.error, onDenied]);

  const start = time && date && date + "T" + time + ":00";
  const uncertain = error === "uncertain";
  const stale = (proposed && expectedVersion !== visit.version) || error === "stale" || !current?.canReschedule || current.version !== visit.version
    || (slots.data && slots.data.version !== visit.version) || slots.error?.status === 409;
  const locked = pending || uncertain || stale || finding;
  const starts = slots.data?.starts ?? [];
  const valid = date >= today && start && starts.includes(start) && start !== visit.start;
  const retry = t("admin.appointmentCalendar.retry");

  async function findNext() {
    const controller = new AbortController();
    nearest.current = controller;
    setFinding(true);
    setError("");
    try {
      const result = await moveAvailability(visit.id, { date, includeNext: true }, controller.signal);
      if (controller.signal.aborted) return;
      if (result.version !== visit.version) setError("stale");
      else if (!result.nearest) setError("noTimes");
      else {
        setDate(result.nearest.slice(0, 10));
        setTime(result.nearest.slice(11, 16));
      }
    } catch (failure) {
      if (appointmentAccessDenied(failure)) onDenied();
      else if (!controller.signal.aborted) setError("failed");
    } finally { if (!controller.signal.aborted) setFinding(false); }
  }

  async function submit(event) {
    event.preventDefault();
    if (busy.current || !online || (!uncertain && (locked || !valid || slots.isError || slots.isFetching))) return;
    if (!uncertain) request.current = { key: crypto.randomUUID(),
      payload: { newStart: start, expectedVersion: visit.version, sendNotification: notify } };
    busy.current = true;
    setPending(true);
    onBusy(true);
    try {
      const result = await reschedule(visit.id, request.current.payload, request.current.key);
      onSuccess(result);
    } catch (failure) {
      if (appointmentAccessDenied(failure)) onDenied();
      else if (failure.response?.data?.code === "APPOINTMENT_SLOT_TAKEN") {
        setError("taken");
        void slots.refetch();
      } else if (failure.status === 409 || failure.status === 404) {
        setError("stale");
        refresh();
      } else setError(!failure.status || failure.status >= 500 ? "uncertain" : "failed");
    } finally {
      busy.current = false;
      setPending(false);
      onBusy(false);
    }
  }

  return <form className="calendar-move" onSubmit={submit} aria-busy={pending}>
    <div><strong>{[visit.customer.firstName, visit.customer.lastName].filter(Boolean).join(" ")}</strong>
      <div>{visit.serviceName}</div></div>
    <TimeCard visit={visit} start={visit.start} title={label("old")} locale={locale} />
    {!proposed && <fieldset className="calendar-create-contact" disabled={locked}>
      <label>{t("admin.appointmentCreation.date")}
        <input ref={first} type="date" required min={today} value={date} className="form-control"
          onChange={event => { setDate(event.target.value); setTime(""); setError(""); }} />
      </label>
      <label>{t("admin.appointmentCreation.time")}
        <select className="form-select" value={time} required disabled={!starts.length}
          onChange={event => { setTime(event.target.value); setError(""); }}>
          <option value="">{t("admin.appointmentCreation.chooseTime")}</option>
          {starts.map(value => <option key={value}>{value.slice(11, 16)}</option>)}
        </select>
      </label>
      <button type="button" className="btn btn-sm btn-outline-secondary" disabled={!online || date < today}
        onClick={findNext}>{t("admin.appointmentCreation.nearest")}</button>
    </fieldset>}
    {start && <><ArrowDown className="mx-auto" size={18} aria-hidden="true" />
      <TimeCard visit={visit} start={start} title={label("next")} locale={locale} /></>}
    <label className="calendar-create-checkbox">
      <input type="checkbox" className="form-check-input" disabled={locked || !hasEmail}
        checked={notify} onChange={event => setNotify(event.target.checked)} />
      <span>{label("notify")}{!hasEmail && <small>{t("admin.appointmentCreation.notifyUnavailable")}</small>}</span>
    </label>
    {!online && <p role="status">{t("admin.appointmentCalendar.offline")}</p>}
    {(slots.isFetching || finding) && <p role="status">{t("admin.appointmentCreation.loading")}</p>}
    {uncertain || stale || error ? <p role="alert">{label(uncertain ? "uncertain" : stale ? "stale" : error)}</p>
      : slots.isError ? <p role="alert">{label("failed")} <button type="button" className="btn btn-sm btn-outline-secondary"
          onClick={() => void slots.refetch()}>{retry}</button></p>
      : slots.data && !slots.isFetching && (!starts.length || (start && !valid)) &&
        <p role="status">{label(start ? "taken" : "noTimes")}</p>}
    <div className="calendar-create-actions">
      <button type="button" className="btn btn-outline-secondary" disabled={pending} onClick={onCancel}>
        {t("admin.appointmentCreation.cancel")}</button>
      <button type="submit" className="btn calendar-create-primary"
        disabled={!online || pending || (!uncertain && (locked || !valid || slots.isError || slots.isFetching))}>
        <CalendarClock size={17} aria-hidden="true" />{uncertain ? retry : label("title")}
      </button>
    </div>
  </form>;
}
