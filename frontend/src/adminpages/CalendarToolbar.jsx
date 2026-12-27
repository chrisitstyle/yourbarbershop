import { Calendar, CalendarDays, CalendarRange, ChevronLeft, ChevronRight, RefreshCw } from "lucide-react";
import { useTranslation } from "react-i18next";

const viewIcons = { day: CalendarDays, week: CalendarRange, month: Calendar };

export default function CalendarToolbar({ view, title, titleRef, onNavigate, onToday, onView, onRefresh, refreshing, refreshDisabled }) {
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
