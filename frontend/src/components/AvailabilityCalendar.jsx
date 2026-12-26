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
  const indexed = new Map((days ?? []).map(day => [day.date, day]));
  const modifier = (status) => date => dateKey(date) >= today && indexed.get(dateKey(date))?.status === status;
  const fullDate = date => new Intl.DateTimeFormat(locale.code, {
    weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: SALON_TIME_ZONE,
  }).format(date);
  return (
    <div className="booking-calendar" aria-busy={loading}>
      <DayPicker mode="single" locale={locale} timeZone={SALON_TIME_ZONE} weekStartsOn={1}
        month={calendarDate(month)} today={calendarDate(today)}
        selected={selectedDate ? calendarDate(selectedDate) : undefined}
        onSelect={date => { if (date) onDateChange(dateKey(date)); }}
        onMonthChange={date => onMonthChange(dateKey(date).slice(0, 7))}
        startMonth={calendarDate(today.slice(0, 7))} endMonth={calendarDate("9999-12")}
        modifiersClassNames={{ abundant: "abundant", limited: "limited", full: "full", closed: "closed" }}
        fixedWeeks navLayout="around" showOutsideDays={false}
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
      <button type="button" className="booking-calendar__today" disabled={disabled || month === today.slice(0, 7)}
        onClick={() => onMonthChange(today.slice(0, 7))}><CalendarDays size={14} aria-hidden="true" />{t("availability.currentMonth")}</button>
      <ul className="booking-calendar__legend" aria-label={t("availability.legend")}>
        {["AVAILABLE", "LIMITED", "FULL", "CLOSED"].map(status => <li key={status}>
          <span className={`booking-calendar__indicator booking-calendar__indicator--${status.toLowerCase()}`} aria-hidden="true" />
          {t(`availability.legendStatus.${status}`)}
        </li>)}
      </ul>
      <p className="booking-picker__hint">{t("availability.overlapHint")}</p>
    </div>
  );
}
