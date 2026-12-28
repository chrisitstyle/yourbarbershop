import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { useTranslation } from "react-i18next";
import { onlineManager, useQuery, useQueryClient } from "@tanstack/react-query";
import FullCalendar from "@fullcalendar/react";
import dayGrid from "@fullcalendar/react/daygrid";
import timeGrid from "@fullcalendar/react/timegrid";
import interaction from "@fullcalendar/react/interaction";
import classic from "@fullcalendar/react/themes/classic";
import polish from "@fullcalendar/react/locales/pl";
import { CalendarCheck, CircleCheck, Lock, Plus } from "lucide-react";
import "@fullcalendar/react/skeleton.css";
import "@fullcalendar/react/themes/classic/theme.css";
import "@fullcalendar/react/themes/classic/palette.css";
import "./styles/AdminAppointmentCalendar.css";
import "./styles/CalendarAppointmentDetails.css";

import useAppointmentCalendarLiveUpdates from "../hooks/useAppointmentCalendarLiveUpdates";
import { useAuth } from "../auth/AuthContextValue";
import { getCurrentDateTime, SALON_TIME_ZONE } from "../api/dataParser";
import { appointmentAccessDenied, getAdminAppointmentAvailability } from "../api/adminAppointmentCreationService";
import useSalonTime from "../hooks/useSalonTime";
import { liveRefresh, appointmentCalendarKey, appointmentCalendarOptions, appointmentDetailsOptions, clearAppointmentCalendar } from "../hooks/appointmentCalendarQueries";
import AdminNavigation from "./AdminNavigation";
import useAppointmentDrag from "./useAppointmentDrag";
import { invalidateBookingAvailability } from "../hooks/bookingAvailabilityQueries";
import CalendarToolbar from "./CalendarToolbar";
import CalendarFilters from "./CalendarFilters";
import CalendarAppointmentDetailsSheet from "./CalendarAppointmentDetailsSheet";
import CalendarAppointmentCreateSheet from "./CalendarAppointmentCreateSheet";
import { AppointmentList, CalendarLegend, VisitContent } from "./CalendarAppointmentPresentation";
import {
  calendarEvents, calendarPeriod, calendarTitle, calendarViews, dateFromCalendar, hasSkippedTime,
  hoursForDate, monthCounts, normalizeCalendarLocation, stepCalendarDate, timelineBounds, timeLabel, timeMinutes,
} from "./utils/appointmentCalendar";

const plugins = [classic, dayGrid, timeGrid, interaction];
const locales = [polish];
const emptyAppointments = [];
const initialSelection = { criteria: {}, revision: 0 };
let filterRevision = 0;
const calendarLayoutWidth = (width) => width < 576 ? 0 : width < 720 ? 576 : 720;
const subscribeOnline = (callback) => onlineManager.subscribe(callback);
const isOnline = () => onlineManager.isOnline();
const namespace = "admin.appointmentCalendar.";

const noChanges = new Set();

function useChangedVisits(visits, period, revision) {
  const previous = useRef(null);
  const [highlight, setHighlight] = useState(null);
  useEffect(() => {
    const prior = previous.current;
    previous.current = { period, revision, visits };
    if (!visits || !prior?.visits || prior.period !== period || prior.revision !== revision) return;
    const known = new Map(prior.visits.map(item => [item.id, item]));
    const ids = new Set(visits.filter(item => JSON.stringify(known.get(item.id)) !== JSON.stringify(item)).map(item => item.id));
    if (!ids.size) return;
    const frame = requestAnimationFrame(() => setHighlight({ period, revision, ids }));
    return () => cancelAnimationFrame(frame);
  }, [visits, period, revision]);
  useEffect(() => {
    if (!highlight) return;
    const timer = setTimeout(() => setHighlight(null), 3000);
    return () => clearTimeout(timer);
  }, [highlight]);
  return highlight?.period === period && highlight.revision === revision ? highlight.ids : noChanges;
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
  const compactMonth = width < 576;
  const [accessDenied, setAccessDenied] = useState(false);
  const queryClient = useQueryClient();
  const [selection, setSelection] = useState(initialSelection);
  const [proposal, setProposal] = useState(null);
  const [selectedId, setSelectedId] = useState(null);
  const [creationSeed, setCreationSeed] = useState(null);
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState(null);
  const [creationNotice, setCreationNotice] = useState("");
  const [filterReset, setFilterReset] = useState(0);
  const addButton = useRef(null);
  const slotCheck = useRef(null);
  const shownCreated = useRef(null);
  const denyCreation = useCallback(() => setAccessDenied(true), []);
  const creationLabel = (key, values) => t("admin.appointmentCreation." + key, values);
  const returnFocus = useRef(null);
  const revealCancelled = useRef(false);
  const applyFilters = useCallback((patch) => {
    if (!patch || "includeCancelled" in patch) revealCancelled.current = Boolean(patch?.includeCancelled);
    const revision = ++filterRevision;
    setSelection((previous) => {
      const criteria = patch ? Object.fromEntries(
        Object.entries({ ...previous.criteria, ...patch }).filter(([, value]) => Boolean(value)),
      ) : {};
      if (JSON.stringify(criteria) === JSON.stringify(previous.criteria)) return previous;
      return Object.keys(criteria).length ? { criteria, revision } : initialSelection;
    });
  }, []);
  const online = useSyncExternalStore(subscribeOnline, isOnline, isOnline);
  const live = useAppointmentCalendarLiveUpdates(user?.role === "ADMIN" && !accessDenied, online, denyCreation);
  const options = appointmentCalendarOptions(user, period, accessDenied, selection);
  const query = useQuery({ ...options, ...liveRefresh, enabled: options.enabled && live.ready, refetchOnMount: "always" });
  const details = useQuery({ ...appointmentDetailsOptions(user, selectedId, accessDenied), ...liveRefresh });
  const forbidden = accessDenied || [query.error?.status, details.error?.status].some((status) => status === 401 || status === 403);
  const [dragSnapshot, setDragSnapshot] = useState(null);
  const data = forbidden ? undefined : dragSnapshot ?? query.data;
  const changed = useChangedVisits(data?.appointments, period, selection.revision);
  const appointments = data?.appointments ?? emptyAppointments;
  const showCancelledRow = view !== "month" && appointments.some((visit) => visit.appointmentStatus === "ANULOWANE");
  const timeZone = data?.timeZone ?? SALON_TIME_ZONE;
  const schedule = data?.openingHours;
  const counts = useMemo(() => view === "month" && compactMonth ? monthCounts(period, appointments) : {},
    [view, compactMonth, period, appointments]);
  const events = useMemo(() => calendarEvents(appointments, view, compactMonth, timeZone, period),
    [appointments, view, compactMonth, timeZone, period]);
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

  useEffect(() => () => slotCheck.current?.abort(), [date, view]);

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

  useLayoutEffect(() => {
    if (!data || !showCancelledRow || !revealCancelled.current) return;
    revealCancelled.current = false;
    gridRef.current.scrollTop = 0;
  }, [data, showCancelledRow]);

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

  const preview = useRef(null);
  const dragOptions = useAppointmentDrag({ gridRef, preview, period, view, online, onDenied: denyCreation,
    onDrag(active) {
      live.sync.drag(active);
      setDragSnapshot(active ? data : null);
    },
    onDrop(visit, start, trigger) {
      openAppointment(visit.id, trigger);
      setProposal({ start, version: visit.version });
    },
  });

  function openAppointment(id, trigger) {
    setProposal(null);
    slotCheck.current?.abort();
    returnFocus.current = trigger;
    setSelectedId(id);
  }

  function restoreAppointmentFocus() {
    const trigger = returnFocus.current;
    returnFocus.current = null;
    (trigger?.isConnected ? trigger : titleRef.current)?.focus({ preventScroll: true });
  }

  function beginCreation(seed) {
    slotCheck.current?.abort();
    setCreationNotice("");
    setCreationSeed(seed);
    setCreating(true);
  }

  async function beginFromGrid(info) {
    if (!online || creating || creationSeed || selectedId || info.jsEvent.button > 0) return;
    if (info.jsEvent.target instanceof Element && info.jsEvent.target.closest(
      ".appointment-calendar-event, .appointment-calendar-buffer, .appointment-calendar-more, button, a, [role='link'], [role='button']"
    )) return;
    if (view === "month") {
      const clickedDay = info.dateStr.slice(0, 10);
      if (clickedDay >= today) beginCreation({ date: clickedDay });
      return;
    }
    if (info.allDay) return;
    const local = getCurrentDateTime(info.date);
    const clickedDay = local.slice(0, 10);
    const time = local.slice(11, 16);
    if (local <= now) return;

    slotCheck.current?.abort();
    const controller = new AbortController();
    slotCheck.current = controller;
    setCreationNotice("");
    try {
      const result = await getAdminAppointmentAvailability(clickedDay, null, controller.signal);
      if (controller.signal.aborted) return;
      if (result.slots.some((slot) => slot.available && slot.time === time)) beginCreation({ date: clickedDay, time });
      else setCreationNotice("unavailableTime");
    } catch (error) {
      if (controller.signal.aborted) return;
      if (appointmentAccessDenied(error)) denyCreation();
      else setCreationNotice("availabilityError");
    }
  }

  function appointmentCreated(appointment, moved = false) {
    live.sync.saved(appointment, moved);
    if (moved) {
      setSelectedId(null);
      shownCreated.current = null;
      void invalidateBookingAvailability(queryClient);
    }
    const createdDate = appointment.start.slice(0, 10);
    setCreated({ moved, id: appointment.id, date: createdDate, time: appointment.start.slice(11, 16), at: Date.now() });
    setCreating(false);
    void queryClient.invalidateQueries({ queryKey: appointmentCalendarKey, refetchType: "none" });
    const ordersKey = appointment.id.startsWith("guest-order:") ? "guestOrders" : "orders";
    void queryClient.invalidateQueries({ queryKey: [ordersKey] });
    if (calendarPeriod(createdDate, view).from === period.from) void query.refetch();
    navigate(view, createdDate);
  }

  function showCreatedAppointment() {
    applyFilters(null);
    setFilterReset((value) => value + 1);
    navigate("day", created.date, true);
  }

  const createdInRange = created && created.date >= period.from && created.date < period.to;
  const createdHidden = createdInRange && selection.revision > 0 && query.dataUpdatedAt >= created.at
    && !appointments.some((visit) => visit.id === created.id);
  useEffect(() => {
    if (!createdInRange || createdHidden || !appointments.some((visit) => visit.id === created.id)
        || shownCreated.current === created.id) return;
    const frame = requestAnimationFrame(() => {
      const entry = gridRef.current?.querySelector(".appointment-calendar-created");
      if (!entry || typeof entry.scrollIntoView !== "function") return;
      shownCreated.current = created.id;
      entry.scrollIntoView({ block: "nearest", inline: "nearest" });
    });
    return () => cancelAnimationFrame(frame);
  }, [appointments, created, createdHidden, createdInRange, view]);

  const title = calendarTitle(period, view, locale);
  const hasSkippedVisit = appointments.some((visit) => hasSkippedTime(visit, timeZone));
  const showError = query.isError && online && !forbidden;

  return (
    <>
      <CalendarToolbar connection={forbidden ? null : live.status} view={view} title={title} titleRef={titleRef}
        onNavigate={(step) => navigate(view, stepCalendarDate(date, view, step))}
        onToday={() => navigate(view, today)} onView={(nextView) => navigate(nextView, date)}
        onRefresh={forbidden || !online ? undefined : () => {
          void query.refetch();
          if (selectedId) void details.refetch();
        }}
        refreshing={query.isFetching || Boolean(selectedId && details.isFetching)} refreshDisabled={forbidden || !online} />
      {!forbidden && <div className="appointment-calendar-create-controls">
        <button type="button" className="btn calendar-create-primary" ref={addButton} disabled={!online}
          onClick={() => beginCreation({ date: date < today ? today : date })}>
          <Plus size={16} aria-hidden="true" /> {creationLabel("title")}
        </button>
        {creationNotice && <p role="status">{creationLabel(creationNotice)}</p>}
        {created && <p role="status" className="calendar-create-success">
          <CircleCheck size={18} aria-hidden="true" />
          <span>{creationLabel(created.moved ? "moved" : "created", {
            date: new Intl.DateTimeFormat(locale, { dateStyle: "long", timeZone: "UTC" }).format(new Date(created.date + "T00:00:00Z")),
            time: created.time,
          })} {createdHidden && creationLabel("hiddenByFilters")}</span>
          {(createdHidden || !createdInRange || (view === "month" && compactMonth)) &&
            <button type="button" className="btn btn-sm btn-outline-secondary" onClick={showCreatedAppointment}>
              {creationLabel("showCreated")}
            </button>}
        </p>}
      </div>}
      {!forbidden && <CalendarFilters key={filterReset} criteria={selection.criteria} serviceNames={data?.serviceNames}
        onApply={applyFilters} locale={locale} />}
      <div className="appointment-calendar-message" aria-live="polite">
        {forbidden ? label("forbidden") : !online ? label("offline") : showError ? label("error")
          : query.isPending ? label("loading") : appointments.length === 0 ? label(selection.revision ? "noResults" : "empty") : null}
        {data && (!online || showError) && " " + label("lastUpdated", {
          time: new Intl.DateTimeFormat(locale, { timeZone, dateStyle: "short", timeStyle: "short" }).format(query.dataUpdatedAt),
        })}
        {showError && <button type="button" onClick={() => void query.refetch()}>{label("retry")}</button>}
        {hasSkippedVisit && <p>{label("clockChange")}</p>}
      </div>
      {forbidden ? null : (
        <>
          <div className="calendar-move-preview" hidden ref={preview} />
          <div ref={gridRef} className="appointment-calendar-grid" aria-busy={query.isPending && online}
               data-calendar-view={view} data-loading={query.isPending && online} role="region" aria-labelledby="appointment-calendar-range" tabIndex={view === "month" ? undefined : 0}>
            <FullCalendar {...dragOptions} ref={calendar} plugins={plugins} locales={locales} locale={locale === "pl" ? "pl" : "en"}
              initialView={calendarViews[initialLocation.view]} initialDate={initialLocation.date}
              timeZone={timeZone} headerToolbar={false}
              firstDay={1} fixedWeekCount={false} showNonCurrentDates allDaySlot={showCancelledRow} allDayText={label("cancelledRow")}
              height="auto" aspectRatio={2.2}
              slotMinTime={bounds ? timeLabel(bounds.min) : "00:00"}
              slotMaxTime={bounds ? timeLabel(bounds.max) : "24:00"}
              slotDuration="00:15" snapDuration="00:05" dateClick={beginFromGrid} slotHeaderInterval="01:00" slotMinHeight={30}
              slotHeaderClass="appointment-calendar-axis" slotHeaderInnerClass="appointment-calendar-axis-label"
              slotLaneClass="appointment-calendar-slot"
              slotHeaderFormat={{ hour: "2-digit", minute: "2-digit", hour12: false }}
              scrollTimeReset={false} eventMinHeight={0} slotEventOverlap={false}
              nowIndicator nowIndicatorSnap={false} businessHours={businessHours}
              nowIndicatorLineClass="appointment-calendar-now-line" nowIndicatorHeaderClass="appointment-calendar-now-marker"
              dayMaxEvents={3} eventDisplay={view === "month" ? "block" : "auto"} eventOrder="visitStart,start,id" eventOrderStrict nextDayThreshold="00:00"
              navLinks navLinkDayClick={goToDay}
              navLinkHint={label("openDay", { date: "$0" })}
              popoverClass="appointment-calendar-extra-visits" moreLinkClass="appointment-calendar-more" moreLinkText={(count) => label("more", { count })}
              moreLinkClick={({ date: day }) => {
                if (view !== "month") return "popover";
                goToDay(day);
                return calendarViews.day;
              }}
              eventClick={({ event, el }) => {
                const appointment = event.extendedProps.appointment;
                if (appointment) openAppointment(appointment.id, el);
              }}
              events={events}
              dayCellClass={({ date: day }) => hoursForDate(schedule, dateFromCalendar(day))?.closed ? "appointment-calendar-closed" : ""}
              dayLaneClass={({ date: day }) => hoursForDate(schedule, dateFromCalendar(day))?.closed ? "appointment-calendar-closed" : ""}
              dayHeaderContent={({ date: day, text, isToday, dayNumberText }) => {
                const closed = hoursForDate(schedule, dateFromCalendar(day))?.closed;
                const closedText = closed ? label("closed") : "";
                return <span className="appointment-calendar-day-header" ref={(node) => {
                  const link = node?.closest('[role="link"]');
                  if (link) link.setAttribute("aria-label", [text, closedText].filter(Boolean).join(" "));
                }}>
                  <span className="appointment-calendar-header-date">
                    {isToday && dayNumberText && text.endsWith(dayNumberText)
                      ? <>{text.slice(0, -dayNumberText.length)}<span className="appointment-calendar-today">{dayNumberText}</span></>
                      : <span className={isToday ? "appointment-calendar-today" : undefined}>{text}</span>}
                  </span>
                  {closed && <span className="appointment-calendar-closed-label">
                    <Lock size={12} aria-hidden="true" /> <span className="appointment-calendar-closed-text">{closedText}</span>
                  </span>}
                </span>;
              }}
              dayCellTopContent={({ date: day, text, isToday }) => {
                const localDay = dateFromCalendar(day);
                const count = compactMonth ? counts[localDay] : 0;
                const closed = hoursForDate(schedule, localDay)?.closed;
                return <span className={"appointment-calendar-date-cell"
                  + (compactMonth && created?.date === localDay && !createdHidden ? " appointment-calendar-created" : "")} data-compact={compactMonth} ref={(node) => {
                  const link = node?.closest('[role="link"]');
                  if (!link || (!count && !closed)) return;
                  const fullDate = new Intl.DateTimeFormat(locale, { timeZone, dateStyle: "long" }).format(day);
                  link.setAttribute("aria-label", [node.textContent.trim(), fullDate,
                    count ? label("count", { count }) : ""].filter(Boolean).join(" · "));
                }}>
                  <span className={isToday ? "appointment-calendar-today" : "appointment-calendar-date-number"}>{text}</span>
                  {count > 0 && <>{" "}<span className="appointment-calendar-count" aria-label={label("count", { count })}>{count}</span></>}
                  {closed && <span className="appointment-calendar-closed-label">
                    <Lock size={12} aria-hidden="true" /><span className="visually-hidden">{label("closed")}</span>
                  </span>}
                </span>;
              }}
              highlightClass="calendar-move-target"
              eventClass={({ event, isMirror }) => event.extendedProps.appointment
                ? "appointment-calendar-event appointment-calendar-status-" + event.extendedProps.appointment.appointmentStatus
                  + (changed.has(event.extendedProps.appointment.id) ? " calendar-live-change" : "")
                  + (isMirror ? " calendar-move-mirror" : "")
                  + (event.allDay ? " appointment-calendar-cancelled-row-event" : "")
                  + (event.extendedProps.appointment.id === created?.id ? " appointment-calendar-created" : "") : ""}
              eventInnerClass="appointment-calendar-event-main" backgroundEventClass="appointment-calendar-buffer"
              eventContent={({ event, isMirror }) => {
                const appointment = event.extendedProps.appointment;
                if (!appointment) return null;
                if (isMirror && view !== "month") {
                  const { start, end, blockedUntil } = appointment;
                  const duration = Date.parse(end + "Z") - Date.parse(start + "Z");
                  const buffer = Date.parse(blockedUntil + "Z") - Date.parse(end + "Z");
                  return <div className="calendar-move-ghost">
                    <strong>{getCurrentDateTime(event.start).slice(11, 16)}–{getCurrentDateTime(event.end).slice(11, 16)}</strong>
                    <span>{appointment.customerDisplayName}</span>
                    {buffer > 0 && duration > 0 && <i aria-hidden="true" style={{ height: (100 * buffer / duration) + "%" }} />}
                  </div>;
                }
                return <VisitContent appointment={appointment} month={view === "month" || event.allDay} t={t} />;
              }}
            />
          </div>
          <CalendarLegend t={t} showBuffer={view !== "month"} showCancelled={selection.criteria.includeCancelled} />
          {appointments.length > 0 && <AppointmentList appointments={appointments} timeZone={timeZone} locale={locale} t={t}
            period={period} onOpen={openAppointment} />}
          <CalendarAppointmentDetailsSheet show={Boolean(selectedId)} query={details} locale={locale} online={online}
            proposal={proposal} today={today} userId={user?.id} onDenied={denyCreation}
            onSuccess={result => appointmentCreated(result, true)}
            onHide={() => setSelectedId(null)} onExited={() => { setProposal(null); restoreAppointmentFocus(); }} />
          {creationSeed && <CalendarAppointmentCreateSheet show={creating} seed={creationSeed} today={today} online={online}
            userId={user?.id} onClose={() => setCreating(false)} onCreated={appointmentCreated} onDenied={denyCreation}
            onExited={() => { setCreationSeed(null); addButton.current?.focus({ preventScroll: true }); }} />}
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
    let layout = calendarLayoutWidth(container.clientWidth);
    setWidth(layout);
    let frame;
    const observer = new ResizeObserver(([entry]) => {
      const next = calendarLayoutWidth(entry.contentRect.width);
      if (next === layout) return;
      layout = next;
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => setWidth(next));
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
