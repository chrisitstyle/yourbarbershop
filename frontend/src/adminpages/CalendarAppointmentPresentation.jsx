import { CalendarCheck, Check, ChevronDown, CircleX } from "lucide-react";
import { Fragment } from "react";
import { hasSkippedTime } from "./utils/appointmentCalendar";

const statusIcons = { NOWE: CalendarCheck, ZREALIZOWANE: Check, ANULOWANE: CircleX };
const namespace = "admin.appointmentCalendar.";

function StatusIcon({ status }) {
  const Icon = statusIcons[status];
  return <Icon size={15} aria-hidden="true" />;
}

export function VisitContent({ appointment, month, t }) {
  const time = appointment.start.slice(11, 16);
  const end = appointment.end.slice(11, 16);
  const name = appointment.customerDisplayName ?? t(namespace + "customer");
  const status = t(namespace + appointment.appointmentStatus);
  const description = [
    time + "–" + end, name, appointment.serviceName, status,
    appointment.appointmentStatus !== "ANULOWANE" && appointment.blockedUntil !== appointment.end
      ? t(namespace + "bufferUntil", { time: appointment.blockedUntil.slice(11, 16) })
      : null,
  ].filter(Boolean).join(" · ");

  return (
    <div className="appointment-calendar-visit" role="img" aria-label={description} ref={(node) => {
      node?.closest('[role="button"],button')?.setAttribute("aria-label", description);
    }}>
      <div className="appointment-calendar-visit-layout" aria-hidden="true">
        <span className="appointment-calendar-visit-time">
          {time}{!month && <span className="appointment-calendar-visit-end">–{end}</span>}
        </span>
        <span className="appointment-calendar-visit-name">{name}</span>
        {!month && <span className="appointment-calendar-visit-service">{appointment.serviceName}</span>}
        <span className="appointment-calendar-visit-status">
          <StatusIcon status={appointment.appointmentStatus} />
          {!month && <span>{status}</span>}
        </span>
      </div>
    </div>
  );
}

export function CalendarLegend({ t, showBuffer, showCancelled }) {
  return (
    <ul className="appointment-calendar-legend" aria-label={t(namespace + "legend")}>
      {Object.keys(statusIcons).filter((status) => status !== "ANULOWANE" || showCancelled).map((status) => (
        <li key={status} className={"appointment-calendar-status-" + status}>
          <StatusIcon status={status} /> {t(namespace + status)}
        </li>
      ))}
      {showBuffer && <li><span className="appointment-calendar-buffer-key" aria-hidden="true" /> {t(namespace + "buffer")}</li>}
    </ul>
  );
}

export function AppointmentList({ appointments, locale, timeZone, t, period, onOpen }) {
  const formatter = new Intl.DateTimeFormat(locale, { timeZone: "UTC", dateStyle: "medium", timeStyle: "short", hourCycle: "h23" });
  const format = (local) => formatter.format(new Date(local + "Z"));
  const dayFormatter = new Intl.DateTimeFormat(locale, { timeZone: "UTC", dateStyle: "full" });
  const groups = new Map();
  for (const visit of appointments) {
    const startDay = visit.start.slice(0, 10);
    const day = startDay < period.from ? period.from : startDay;
    if (!groups.has(day)) groups.set(day, []);
    groups.get(day).push(visit);
  }
  return (
    <details className="appointment-calendar-list">
      <summary>
        <ChevronDown size={16} aria-hidden="true" />
        <span>{t(namespace + "list")}</span>
        <span className="appointment-calendar-list-count">
          <span aria-hidden="true">{appointments.length}</span>
          <span className="visually-hidden">{t(namespace + "count", { count: appointments.length })}</span>
        </span>
      </summary>
      <div className="calendar-list-groups">
        {[...groups].map(([day, visits]) => <Fragment key={day}>
          <h3>{dayFormatter.format(new Date(day + "T00:00:00Z"))}</h3>
          <ul>
            {visits.map((visit) => (
              <li key={visit.id} className={"appointment-calendar-status-" + visit.appointmentStatus}>
                <button type="button" className="calendar-list-visit" onClick={(event) => onOpen(visit.id, event.currentTarget)}>
                  <strong>{format(visit.start)} – {format(visit.end)}</strong>
                  <span className="appointment-calendar-list-name">{visit.customerDisplayName ?? t(namespace + "customer")}</span>
                  <span>{visit.serviceName}</span>
                  <span className="appointment-calendar-list-status">
                    <StatusIcon status={visit.appointmentStatus} /> {t(namespace + visit.appointmentStatus)}
                  </span>
                  {visit.appointmentStatus !== "ANULOWANE" && visit.blockedUntil !== visit.end && <small>{t(namespace + "bufferUntil", { time: format(visit.blockedUntil) })}</small>}
                  {hasSkippedTime(visit, timeZone) && <small>{t(namespace + "clockChange")}</small>}
                </button>
              </li>
            ))}
          </ul>
        </Fragment>)}
      </div>
    </details>
  );
}
