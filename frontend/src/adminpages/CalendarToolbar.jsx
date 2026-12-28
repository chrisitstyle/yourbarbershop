import { Calendar, CalendarDays, CalendarRange, ChevronLeft, ChevronRight, RefreshCw, Radio, Clock3, WifiOff } from "lucide-react";
import { useTranslation } from "react-i18next";

const viewIcons = { day: CalendarDays, week: CalendarRange, month: Calendar };

const connectionIcons = { live: Radio, reconnecting: RefreshCw, polling: Clock3, offline: WifiOff };

function CalendarLiveStatus({ status, label }) {
  const Icon = connectionIcons[status];
  const text = label("connection." + status);
  return <span className="calendar-live-status" data-status={status} role="status" title={text}>
    <Icon size={16} aria-hidden="true" /><span>{text}</span>
  </span>;
}

export default function CalendarToolbar({ connection, view, title, titleRef, onNavigate, onToday, onView, onRefresh, refreshing, refreshDisabled }) {
  const { t } = useTranslation();
  const label = (name) => t("admin.appointmentCalendar." + name);
  return (
    <div className="appointment-calendar-toolbar">
      <div className="appointment-calendar-controls appointment-calendar-navigation">
        <button type="button" onClick={onToday}>{label("today")}</button>
        <button type="button" aria-label={label("previous")} onClick={() => onNavigate(-1)}>
          <ChevronLeft size={18} aria-hidden="true" />
        </button>
        <button type="button" aria-label={label("next")} onClick={() => onNavigate(1)}>
          <ChevronRight size={18} aria-hidden="true" />
        </button>
        <button type="button" aria-label={label("refresh")} aria-disabled={refreshing || refreshDisabled} onClick={refreshing || refreshDisabled ? undefined : onRefresh}>
          <RefreshCw size={17} aria-hidden="true" className={refreshing ? "appointment-calendar-refreshing" : undefined} />
        </button>
        {connection && <CalendarLiveStatus status={connection} label={label} />}
      </div>
      <h2 id="appointment-calendar-range" tabIndex={-1} ref={titleRef}>{title}</h2>
      <div className="appointment-calendar-controls appointment-calendar-views" role="group" aria-label={label("view")}>
        {Object.entries(viewIcons).map(([name, Icon]) => (
          <button key={name} type="button" aria-pressed={name === view} onClick={() => onView(name)}>
            <Icon size={16} aria-hidden="true" /> {label(name)}
          </button>
        ))}
      </div>
    </div>
  );
}
