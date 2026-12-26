import { useLayoutEffect, useRef } from "react";
import { DayPicker, TZDate } from "@daypicker/react";
import { pl, enGB } from "@daypicker/react/locale";
import { ChevronLeft, ChevronRight, CalendarDays } from "lucide-react";
import { useTranslation } from "react-i18next";
import { SALON_TIME_ZONE } from "../api/dataParser";

function calendarDate(value) {
  const [year, month, day = 1] = value.split("-").map(Number);
  return new TZDate(year, month - 1, day, 12, 0, 0, SALON_TIME_ZONE);
}
function dateKey(date) {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
}

export default function AvailabilityCalendar({ month, today, selectedDate, days, loading, disabled, onMonthChange, onDateChange }) {
  const { t, i18n } = useTranslation();
  const locale = i18n.resolvedLanguage?.startsWith("pl") ? pl : enGB;
  const currentMonth = today.slice(0, 7);
  const canReturn = month > currentMonth;
  const calendar = useRef(null);
  const pendingFocus = useRef(null);
  const indexed = new Map((days ?? []).map(day => [day.date, day]));
  const modifier = (status) => date => dateKey(date) >= today && indexed.get(dateKey(date))?.status === status;
  const fullDate = date => new Intl.DateTimeFormat(locale.code, {
    weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: SALON_TIME_ZONE,
  }).format(date);
  function focusNavigation() {
    const next = calendar.current.querySelector(".rdp-button_next");
    next.focus({ preventScroll: true });
    return next;
  }

  function handleCalendarKey(event) {
    if (!["Home", "End", "PageUp", "PageDown"].includes(event.key)) return;
    const cell = event.target.closest("[data-day]");
    if (!cell) return;

    event.preventDefault();
    event.stopPropagation();
    if (event.key === "Home" || event.key === "End") {
      const row = cell.closest("tr");
      const buttons = row.querySelectorAll(".rdp-day_button:not(:disabled)");
      const edge = event.key === "Home" ? buttons[0] : buttons[buttons.length - 1];
      edge?.focus({ preventScroll: true });
      return;
    }

    // DayPicker skips dates without loaded availability. Load the target month
    // first and keep focus on a stable control while its dates are unavailable.
    const target = calendarDate(month);
    target.setMonth(target.getMonth() + (event.key === "PageUp" ? -1 : 1) * (event.shiftKey ? 12 : 1));
    if (target.getFullYear() < 1 || target.getFullYear() > 9999) return;
    const targetMonth = dateKey(target).slice(0, 7);
    if (targetMonth < currentMonth) return;

    pendingFocus.current = { month: targetMonth, day: Number(cell.dataset.day.slice(-2)), anchor: focusNavigation() };
    onMonthChange(targetMonth);
  }

  useLayoutEffect(() => {
    const request = pendingFocus.current;
    if (!request) return;
    if (month !== request.month || document.activeElement !== request.anchor || disabled) {
      pendingFocus.current = null;
      return;
    }
    if (loading || !days) return;

    const buttons = [...calendar.current.querySelectorAll(".rdp-day_button:not(:disabled)")];
    const distance = button => Math.abs(Number(button.closest("[data-day]").dataset.day.slice(-2)) - request.day);
    buttons.sort((a, b) => distance(a) - distance(b));
    buttons[0]?.focus({ preventScroll: true });
    pendingFocus.current = null;
  }, [month, loading, disabled, days]);

  return (
    <div ref={calendar} className="booking-calendar" aria-busy={loading} onKeyDownCapture={handleCalendarKey}>
      {canReturn && <button type="button" className="booking-calendar__today"
        aria-label={t("availability.currentMonth")}
        onClick={() => { focusNavigation(); onMonthChange(currentMonth); }}>
        <CalendarDays size={16} aria-hidden="true" />
        <span>{t("availability.currentMonth")}</span>
      </button>}
      <DayPicker mode="single" locale={locale} timeZone={SALON_TIME_ZONE} weekStartsOn={1}
        month={calendarDate(month)} today={calendarDate(today)}
        selected={selectedDate ? calendarDate(selectedDate) : undefined}
        onSelect={date => { if (date) onDateChange(dateKey(date)); }}
        onMonthChange={date => onMonthChange(dateKey(date).slice(0, 7))}
        startMonth={calendarDate(currentMonth)} endMonth={calendarDate("9999-12")}
        modifiersClassNames={{ abundant: "abundant", limited: "limited", full: "full", closed: "closed" }}
        navLayout="around" showOutsideDays={false}
        disabled={date => disabled || loading || dateKey(date) < today || !["AVAILABLE", "LIMITED"].includes(indexed.get(dateKey(date))?.status)}
        modifiers={{ abundant: modifier("AVAILABLE"), limited: modifier("LIMITED"), full: modifier("FULL"), closed: modifier("CLOSED") }}
        labels={{
          labelNext: () => t("availability.nextMonth"),
          labelPrevious: () => t("availability.previousMonth"),
          labelGrid: date => new Intl.DateTimeFormat(locale.code, {month: "long", year: "numeric", timeZone: SALON_TIME_ZONE}).format(date),
          labelDayButton: date => {
            const key = dateKey(date);
            const day = indexed.get(key);
            const status = key < today ? "PAST" : day?.status;
            return `${fullDate(date)}${key === today ? `, ${t("availability.today")}` : ""}${key === selectedDate ? `, ${t("availability.selected")}` : ""} — ${loading || !status ? t("availability.unknown") : t(`availability.status.${status}`)}${day?.availableStartCount ? `, ${t("availability.startCount", {count: day.availableStartCount})}` : ""}`;
          },
        }}
        components={{ Chevron: ({orientation}) => orientation === "left" ? <ChevronLeft size={18} aria-hidden="true" /> : <ChevronRight size={18} aria-hidden="true" /> }}
      />
      <ul className="booking-calendar__legend" aria-label={t("availability.legend")}>
        {["AVAILABLE", "LIMITED", "FULL", "CLOSED"].map(status => <li key={status}>
          <span className={`booking-calendar__indicator booking-calendar__indicator--${status.toLowerCase()}`} aria-hidden="true" />
          {t(`availability.legendStatus.${status}`)}
        </li>)}
      </ul>
    </div>
  );
}
