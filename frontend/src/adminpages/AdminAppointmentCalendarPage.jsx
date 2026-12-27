import { useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { useTranslation } from "react-i18next";
import { onlineManager, useQuery, useQueryClient } from "@tanstack/react-query";
import FullCalendar from "@fullcalendar/react";
import dayGrid from "@fullcalendar/react/daygrid";
import timeGrid from "@fullcalendar/react/timegrid";
import classic from "@fullcalendar/react/themes/classic";
import polish from "@fullcalendar/react/locales/pl";
import { CalendarCheck, Check } from "lucide-react";
import "@fullcalendar/react/skeleton.css";
import "@fullcalendar/react/themes/classic/theme.css";
import "@fullcalendar/react/themes/classic/palette.css";
import "./styles/AdminAppointmentCalendar.css";

import { useAuth } from "../auth/AuthContextValue";
import { SALON_TIME_ZONE } from "../api/dataParser";
import useSalonTime from "../hooks/useSalonTime";
import { appointmentCalendarOptions, clearAppointmentCalendar } from "../hooks/appointmentCalendarQueries";
import AdminNavigation from "./AdminNavigation";
import CalendarToolbar from "./CalendarToolbar";
import {
  calendarEvents, calendarPeriod, calendarTitle, calendarViews, dateFromCalendar, hasSkippedTime,
  hoursForDate, monthCounts, normalizeCalendarLocation, stepCalendarDate, timelineBounds, timeLabel, timeMinutes,
} from "./utils/appointmentCalendar";

const plugins = [classic, dayGrid, timeGrid];
const locales = [polish];
const emptyAppointments = [];
const statusIcons = { NOWE: CalendarCheck, ZREALIZOWANE: Check };
const subscribeOnline = (callback) => onlineManager.subscribe(callback);
const isOnline = () => onlineManager.isOnline();
const namespace = "admin.appointmentCalendar.";

function StatusIcon({ status }) {
  const Icon = statusIcons[status];
  return <Icon size={14} aria-hidden="true" />;
}

function VisitContent({ appointment, month, t }) {
  const time = appointment.start.slice(11, 16);
  const end = appointment.end.slice(11, 16);
  const name = appointment.customerDisplayName ?? t(namespace + "customer");
  const status = t(namespace + appointment.appointmentStatus);
  return (
    <div className="appointment-calendar-visit">
      <span className="appointment-calendar-visit-first">
        <span className="appointment-calendar-visit-time">{time}<span className="appointment-calendar-visit-end">–{end}</span></span>
        <span className="appointment-calendar-visit-name">{name}</span>
        <StatusIcon status={appointment.appointmentStatus} />
      </span>
      {!month && <span className="appointment-calendar-visit-service">{appointment.serviceName} · {status}</span>}
    </div>
  );
}

function CalendarLegend({ t }) {
  return (
    <ul className="appointment-calendar-legend" aria-label={t(namespace + "legend")}>
      {Object.keys(statusIcons).map((status) => (
        <li key={status} className={"appointment-calendar-status-" + status}>
          <StatusIcon status={status} /> {t(namespace + status)}
        </li>
      ))}
      <li><span className="appointment-calendar-buffer-key" aria-hidden="true" /> {t(namespace + "buffer")}</li>
    </ul>
  );
}

function AppointmentList({ appointments, locale, timeZone, t }) {
  const formatter = new Intl.DateTimeFormat(locale, { timeZone: "UTC", dateStyle: "medium", timeStyle: "short", hourCycle: "h23" });
  const format = (local) => formatter.format(new Date(local + "Z"));
  return (
    <details className="appointment-calendar-list">
      <summary>{t(namespace + "list")}</summary>
      <ul>
        {appointments.map((visit) => (
          <li key={visit.id}>
            <strong>{format(visit.start)} – {format(visit.end)}</strong>
            {" · "}{visit.customerDisplayName ?? t(namespace + "customer")}
            {" · "}{visit.serviceName}{" · "}{t(namespace + visit.appointmentStatus)}
            {visit.blockedUntil !== visit.end && <> · {t(namespace + "bufferUntil", { time: format(visit.blockedUntil) })}</>}
            {hasSkippedTime(visit, timeZone) && <> · {t(namespace + "clockChange")}</>}
          </li>
        ))}
      </ul>
    </details>
  );
}

function CalendarSchedule({ width, user }) {
  const { t, i18n } = useTranslation();
  const label = (key, values) => t(namespace + key, values);
  const locale = i18n.resolvedLanguage?.startsWith("pl") ? "pl" : "en-GB";
  const { now } = useSalonTime();
  const today = now.slice(0, 10);
  const [params, setParams] = useSearchParams();
  const { view, date } = normalizeCalendarLocation(params, today, width);
  const period = useMemo(() => calendarPeriod(date, view), [date, view]);
  const compactMonth = width < 480;
  const [accessDenied, setAccessDenied] = useState(false);
  const queryClient = useQueryClient();
  const query = useQuery(appointmentCalendarOptions(user, period, accessDenied));
  const forbidden = accessDenied || query.error?.status === 403 || query.error?.status === 401;
  const online = useSyncExternalStore(subscribeOnline, isOnline, isOnline);
  const data = forbidden ? undefined : query.data;
  const appointments = data?.appointments ?? emptyAppointments;
  const timeZone = data?.timeZone ?? SALON_TIME_ZONE;
  const schedule = data?.openingHours;
  const counts = useMemo(() => view === "month" && compactMonth ? monthCounts(period, appointments) : {},
    [view, compactMonth, period, appointments]);
  const events = useMemo(() => calendarEvents(appointments, view, compactMonth, timeZone),
    [appointments, view, compactMonth, timeZone]);
  const businessHours = useMemo(() => {
    if (!schedule) return false;
    const days = ["SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY"];
    return days.flatMap((day, index) => {
      const hours = schedule[day];
      return hours?.open ? [{ daysOfWeek: [index], startTime: hours.open, endTime: hours.close }] : [];
    });
  }, [schedule]);
  const bounds = useMemo(() => view === "month" ? null : timelineBounds(period, schedule, appointments),
    [view, period, schedule, appointments]);
  const calendar = useRef(null);
  const gridRef = useRef(null);
  const titleRef = useRef(null);
  const [initialLocation] = useState({ view, date });
  const scrolledLocation = useRef(null);
  const focusDate = useRef(false);

  useEffect(() => {
    if (params.getAll("view").length === 1 && params.get("view") === view
        && params.getAll("date").length === 1 && params.get("date") === date) return;
    const next = new URLSearchParams(params);
    next.set("view", view);
    next.set("date", date);
    setParams(next, { replace: true });
  }, [date, params, setParams, view]);

  useEffect(() => {
    if (forbidden) setAccessDenied(true);
    if (accessDenied) clearAppointmentCalendar(queryClient);
  }, [forbidden, accessDenied, queryClient]);

  useLayoutEffect(() => {
    const api = calendar.current?.getApi();
    if (!api) return;
    if (api.view.type !== calendarViews[view] || dateFromCalendar(api.getDate()) !== date) {
      api.changeView(calendarViews[view], date);
    }
    if (focusDate.current) {
      titleRef.current?.focus();
      focusDate.current = false;
    }
  }, [date, view, forbidden]);

  useEffect(() => {
    const grid = gridRef.current;
    if (!data || !grid || !bounds || scrolledLocation.current === view + date) return;
    const showNow = view === "day" && date === today;
    const position = showNow ? Math.min(bounds.max - 15, timeMinutes(now.slice(11)) - 30) : bounds.opening;
    const slotTime = timeLabel(Math.max(bounds.min, Math.floor(position / 15) * 15));
    const slot = grid.querySelector('.appointment-calendar-slot[data-time^="' + slotTime + '"]');
    if (!slot) return;
    scrolledLocation.current = view + date;
    const headerHeight = grid.querySelector('[role="columnheader"]')?.getBoundingClientRect().height ?? 0;
    grid.scrollTop += slot.getBoundingClientRect().top - grid.getBoundingClientRect().top - headerHeight;
  }, [data, bounds, date, now, today, view]);

  function navigate(nextView, nextDate, focus = false) {
    if (nextView === view && nextDate === date) return;
    focusDate.current = focus;
    const next = new URLSearchParams(params);
    next.set("view", nextView);
    next.set("date", nextDate);
    setParams(next);
  }

  function goToDay(day) {
    navigate("day", dateFromCalendar(day), true);
  }

  const title = calendarTitle(period, view, locale);
  const hasSkippedVisit = appointments.some((visit) => hasSkippedTime(visit, timeZone));
  const showError = query.isError && online && !forbidden;

  return (
    <>
      <CalendarToolbar view={view} title={title} titleRef={titleRef}
        onNavigate={(step) => navigate(view, stepCalendarDate(date, view, step))}
        onToday={() => navigate(view, today)} onView={(nextView) => navigate(nextView, date)}
        onRefresh={forbidden || !online ? undefined : () => void query.refetch()}
        refreshing={query.isFetching} refreshDisabled={forbidden || !online} />
      <div className="appointment-calendar-message" aria-live="polite">
        {forbidden ? label("forbidden") : !online ? label("offline") : showError ? label("error")
          : query.isPending ? label("loading") : appointments.length === 0 ? label("empty") : null}
        {data && (!online || showError) && " " + label("lastUpdated", {
          time: new Intl.DateTimeFormat(locale, { timeZone, dateStyle: "short", timeStyle: "short" }).format(query.dataUpdatedAt),
        })}
        {showError && <button type="button" onClick={() => void query.refetch()}>{label("retry")}</button>}
        {hasSkippedVisit && <p>{label("clockChange")}</p>}
      </div>
      {forbidden ? null : (
        <>
          <div ref={gridRef} className="appointment-calendar-grid" aria-busy={query.isPending && online}
               data-calendar-view={view} data-loading={query.isPending && online} role="region" aria-labelledby="appointment-calendar-range" tabIndex={view === "month" ? undefined : 0}>
            <FullCalendar ref={calendar} plugins={plugins} locales={locales} locale={locale === "pl" ? "pl" : "en"}
              initialView={calendarViews[initialLocation.view]} initialDate={initialLocation.date}
              timeZone={timeZone} headerToolbar={false}
              firstDay={1} fixedWeekCount={false} showNonCurrentDates allDaySlot={false}
              height="auto" aspectRatio={2.2} stickyHeaderDates
              slotMinTime={bounds ? timeLabel(bounds.min) : "00:00"}
              slotMaxTime={bounds ? timeLabel(bounds.max) : "24:00"}
              slotDuration="00:15" slotHeaderInterval="01:00" slotMinHeight={23} slotLaneClass="appointment-calendar-slot"
              slotHeaderFormat={{ hour: "2-digit", minute: "2-digit", hour12: false }}
              scrollTimeReset={false} eventMinHeight={0} eventShortHeight={25} slotEventOverlap={false}
              nowIndicator nowIndicatorSnap={false} businessHours={businessHours}
              dayMaxEvents={3} eventOrder="start,id" eventOrderStrict nextDayThreshold="00:00"
              navLinks navLinkDayClick={goToDay}
              navLinkHint={label("openDay", { date: "$0" })}
              moreLinkText={(count) => label("more", { count })}
              moreLinkClick={({ date: day }) => { goToDay(day); return calendarViews.day; }}
              events={events}
              dayCellClass={({ date: day }) => hoursForDate(schedule, dateFromCalendar(day))?.closed ? "appointment-calendar-closed" : ""}
              dayLaneClass={({ date: day }) => hoursForDate(schedule, dateFromCalendar(day))?.closed ? "appointment-calendar-closed" : ""}
              dayHeaderContent={({ date: day, text }) => {
                const closed = hoursForDate(schedule, dateFromCalendar(day))?.closed;
                const closedText = closed ? label("closed") : "";
                return <span ref={(node) => {
                  const link = node?.closest('[role="link"]');
                  if (link) link.setAttribute("aria-label", node.textContent);
                }}>{text}{closed && <>{" "}<small>{closedText}</small></>}</span>;
              }}
              dayCellTopContent={({ date: day, text }) => {
                const localDay = dateFromCalendar(day);
                return <>
                  {text}
                  {compactMonth && counts[localDay] > 0 && <span className="appointment-calendar-count" aria-label={label("count", { count: counts[localDay] })}>{counts[localDay]}</span>}
                  {hoursForDate(schedule, localDay)?.closed && (
                    <small className="appointment-calendar-closed-label"><span aria-hidden="true">–</span><span className="visually-hidden">{label("closed")}</span></small>
                  )}
                </>;
              }}
              eventClass={({ event }) => event.extendedProps.appointment
                ? "appointment-calendar-event appointment-calendar-status-" + event.extendedProps.appointment.appointmentStatus : ""}
              backgroundEventClass="appointment-calendar-buffer"
              eventContent={({ event }) => event.extendedProps.appointment ? <VisitContent appointment={event.extendedProps.appointment} month={view === "month"} t={t} /> : null}
            />
          </div>
          <CalendarLegend t={t} />
          {appointments.length > 0 && <AppointmentList appointments={appointments} timeZone={timeZone} locale={locale} t={t} />}
        </>
      )}
    </>
  );
}

export default function AdminAppointmentCalendarPage() {
  const { t } = useTranslation();
  const { user } = useAuth();
  const navigate = useNavigate();
  const containerRef = useRef(null);
  const [width, setWidth] = useState(null);
  const [openMenu, setOpenMenu] = useState(null);

  useLayoutEffect(() => {
    const container = containerRef.current;
    setWidth(container.clientWidth);
    let frame;
    const observer = new ResizeObserver(([entry]) => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => setWidth(Math.floor(entry.contentRect.width)));
    });
    observer.observe(container);
    return () => {
      cancelAnimationFrame(frame);
      observer.disconnect();
    };
  }, []);

  return (
    <section className="admin-panel-wrapper appointment-calendar-page" aria-labelledby="appointment-calendar-title">
      <AdminNavigation activeView="calendar" openMenu={openMenu} onMenuChange={setOpenMenu}
        onSelect={(view) => navigate("/adminpanel", { state: { adminView: view } })} />
      <h1 id="appointment-calendar-title"><CalendarCheck size={26} aria-hidden="true" /> {t(namespace + "title")}</h1>
      <div ref={containerRef}>
        {width !== null && <CalendarSchedule key={user?.id + ":" + user?.role} width={width} user={user} />}
      </div>
    </section>
  );
}
