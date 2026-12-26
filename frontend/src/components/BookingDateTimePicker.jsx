import { useState } from "react";
import { useTranslation } from "react-i18next";
import useMonthlyAvailability from "../hooks/useMonthlyAvailability";
import AvailabilityCalendar from "./AvailabilityCalendar";
import AvailableTimeSlots from "./AvailableTimeSlots";
import "./styles/BookingDateTimePicker.css";

export default function BookingDateTimePicker({ offerId, selectedDate, selectedTime, onDateChange, onTimeChange,
  availability, now, disabled, notice, timeLabel }) {
  const { t, i18n } = useTranslation();
  const today = now.slice(0, 10);
  const [viewMonth, setViewMonth] = useState(today.slice(0, 7));
  const month = viewMonth < today.slice(0, 7) ? today.slice(0, 7) : viewMonth;
  const monthly = useMonthlyAvailability(offerId, month, today);
  const usable = availability.isOnline && !availability.isError && availability.fetchStatus !== "paused";
  const monthUsable = availability.isOnline && !monthly.isError && monthly.fetchStatus !== "paused";
  const slots = (availability.data?.slots ?? []).filter(slot => slot.available && `${selectedDate}T${slot.time}:00` > now);
  const monthLoading = monthly.isPending && monthly.fetchStatus !== "paused";
  const dayLoading = Boolean(selectedDate) && availability.isPending && availability.fetchStatus !== "paused";
  const dateTitle = selectedDate ? new Intl.DateTimeFormat(i18n.resolvedLanguage?.startsWith("pl") ? "pl-PL" : "en-GB", {
    weekday: "long", year: "numeric", month: "long", day: "numeric", timeZone: "UTC",
  }).format(new Date(`${selectedDate}T12:00:00Z`)) : "";
  function changeMonth(value) {
    setViewMonth(value);
    onDateChange("");
  }
  return (
    <fieldset className="booking-picker" disabled={disabled}>
      <legend className="form-label">{t("orders.selectDate")}</legend>
      {!offerId ? <p className="booking-picker__message" role="status">{t("availability.chooseService")}</p> : <>
        <AvailabilityCalendar month={month} today={today} selectedDate={selectedDate}
          days={monthUsable ? monthly.data?.days : undefined} loading={monthLoading} disabled={disabled || !monthUsable}
          onMonthChange={changeMonth} onDateChange={onDateChange} />
        <div className="booking-picker__message" role="status" aria-live="polite" aria-atomic="true">
          {!monthUsable ? t(availability.isOnline ? "availability.monthError" : "availability.offline")
            : monthLoading ? t("availability.loadingMonth")
            : monthly.isFetching ? t("availability.refreshing")
            : !monthly.data?.days.some(day => ["AVAILABLE", "LIMITED"].includes(day.status) && day.date >= today) ? t("availability.emptyMonth")
            : !selectedDate ? t("availability.chooseDay") : ""}
        </div>
        {!monthUsable && <button type="button" className="booking-picker__retry" onClick={() => void monthly.refetch()}>{t("availability.retry")}</button>}
        <section className="booking-picker__day" aria-label={timeLabel}>
          {selectedDate && <h3 className="booking-picker__date">{dateTitle}</h3>}
          <div role="status" aria-live="polite" aria-atomic="true" className="booking-picker__message">
            {!selectedDate ? "" : !usable ? t(availability.isOnline ? "availability.unavailable" : "availability.offline")
              : dayLoading ? t("availability.loading") : notice === "stale" ? t("availability.stale")
              : availability.data?.closed ? t("availability.closed") : !slots.length ? t("availability.full")
              : t("availability.startCount", {count: slots.length})}
          </div>
          {dayLoading && <div className="booking-times__skeleton" aria-hidden="true">{Array.from({length: 6}, (_, i) => <span key={i} />)}</div>}
          {selectedDate && !usable && <button type="button" className="booking-picker__retry" onClick={() => void availability.refetch()}>{t("availability.retry")}</button>}
          <AvailableTimeSlots slots={selectedDate && usable ? slots : []} selectedTime={selectedTime}
            onTimeChange={onTimeChange} disabled={disabled || !usable || dayLoading} label={timeLabel} />
        </section>
      </>}
    </fieldset>
  );
}
