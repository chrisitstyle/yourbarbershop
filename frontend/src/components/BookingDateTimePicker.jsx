import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { onlineManager, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { getCurrentDateTime } from "../api/dataParser";
import { dailyAvailabilityOptions, invalidateBookingAvailability } from "../hooks/bookingAvailabilityQueries";
import NextAvailableSlot from "./NextAvailableSlot";
import useMonthlyAvailability from "../hooks/useMonthlyAvailability";
import AvailabilityCalendar from "./AvailabilityCalendar";
import AvailableTimeSlots from "./AvailableTimeSlots";
import "./styles/BookingDateTimePicker.css";

export default function BookingDateTimePicker({ offerId, selectedDate, selectedTime, onDateChange, onTimeChange,
  availability, now, refreshTime = getCurrentDateTime, disabled, notice, timeLabel, onVerifiedSelection }) {
  const { t, i18n } = useTranslation();
  const today = now.slice(0, 10);
  const [viewMonth, setViewMonth] = useState("");
  const month = viewMonth < today.slice(0, 7) ? today.slice(0, 7) : viewMonth;
  const currentMonth = today.slice(0, 7);
  const expanded = useMonthlyAvailability(offerId, currentMonth, today, { includeNext: true, poll: false });
  const separate = useMonthlyAvailability(month !== currentMonth || expanded.isError ? offerId : "", month, today, { poll: false });
  const monthly = month === currentMonth && !expanded.isError ? expanded : separate;
  const proposal = expanded.data?.nextAvailability;
  const slot = proposal?.slot;
  const visit = slot ? slot.date + "T" + slot.time + ":00" : "";
  const expired = Boolean(visit && visit <= now);
  const client = useQueryClient();
  const attempt = useRef(null);
  const expiredRefresh = useRef("");
  const [checking, setChecking] = useState(null);
  const [feedback, setFeedback] = useState(null);
  const checkingHere = checking?.offerId === offerId && checking.today === today && availability.isOnline && !disabled;
  const refresh = expanded.refetch;
  const refreshSeparate = separate.refetch;
  const useSeparateMonth = month !== currentMonth || expanded.isError;

  useEffect(() => {
    if (!offerId) return;
    const interval = setInterval(() => {
      if (!onlineManager.isOnline() || document.visibilityState !== "visible") return;
      void refresh({ cancelRefetch: false });
      if (useSeparateMonth) void refreshSeparate({ cancelRefetch: false });
    }, 120_000);
    return () => clearInterval(interval);
  }, [offerId, refresh, refreshSeparate, useSeparateMonth]);

  useLayoutEffect(() => () => { attempt.current = null; }, [offerId, today, disabled, availability.isOnline]);
  useEffect(() => {
    if (!expired || !availability.isOnline) return;
    const key = offerId + "/" + visit;
    if (expiredRefresh.current === key) return;
    expiredRefresh.current = key;
    void refresh({ cancelRefetch: false });
  }, [offerId, visit, expired, availability.isOnline, refresh]);

  function cancelShortcut() {
    attempt.current = null;
    setChecking(null);
    setFeedback(null);
  }

  async function chooseNext() {
    if (!slot || attempt.current || disabled || expired || !onlineManager.isOnline()) return;
    const request = { offerId, today };
    attempt.current = request;
    setChecking(request);
    setFeedback(null);
    const options = dailyAvailabilityOptions(offerId, slot.date);
    const stillCurrent = () => attempt.current === request && onlineManager.isOnline();
    const isFuture = () => visit > now && visit > refreshTime();

    async function slotLost() {
      if (!stillCurrent()) return;
      setFeedback({ offerId, today, message: "lost" });
      await invalidateBookingAvailability(client, slot.date, { includeDay: false });
    }

    try {
      if (!isFuture()) return await slotLost();
      await client.cancelQueries({ queryKey: options.queryKey, exact: true });
      if (!stillCurrent()) return;
      const data = await client.fetchQuery(options);
      if (!stillCurrent()) return;
      if (data.date !== slot.date || Number(data.offerId) !== Number(offerId) || !isFuture()
          || !data.slots.some(item => item.time === slot.time && item.available)) {
        return await slotLost();
      }
      const target = slot.date.slice(0, 7);
      const key = target === currentMonth
        ? ["appointmentMonthlyAvailability", Number(offerId), target, "withNext", today]
        : ["appointmentMonthlyAvailability", Number(offerId), target];
      const cachedDay = client.getQueryData(key)?.days.find(day => day.date === slot.date);
      if (cachedDay && !["AVAILABLE", "LIMITED"].includes(cachedDay.status)) {
        void client.invalidateQueries({ queryKey: key, exact: true });
      }
      setViewMonth(target);
      onVerifiedSelection(slot.date, slot.time, client.getQueryData(options.queryKey));
    } catch (error) {
      if (!stillCurrent()) return;
      if (error.status === 400 || error.response?.status === 400 || !isFuture()) await slotLost();
      else setFeedback({ offerId, today, message: "verificationError" });
    } finally {
      if (attempt.current === request) attempt.current = null;
      setChecking(current => current === request ? null : current);
    }
  }
  const usable = availability.isOnline && !availability.isError && availability.fetchStatus !== "paused";
  const monthUsable = availability.isOnline && !monthly.isError && monthly.fetchStatus !== "paused";
  const slots = (availability.data?.slots ?? []).filter(slot => slot.available && `${selectedDate}T${slot.time}:00` > now);
  const monthLoading = monthly.isPending && monthly.fetchStatus !== "paused";
  const dayLoading = Boolean(selectedDate) && availability.isPending && availability.fetchStatus !== "paused";
  const dateTitle = selectedDate ? new Intl.DateTimeFormat(i18n.resolvedLanguage?.startsWith("pl") ? "pl-PL" : "en-GB", {
    weekday: "long", year: "numeric", month: "long", day: "numeric", timeZone: "UTC",
  }).format(new Date(`${selectedDate}T12:00:00Z`)) : "";
  function changeMonth(value) {
    cancelShortcut();
    setViewMonth(value);
    onDateChange("");
  }
  return (<>
    {offerId && <NextAvailableSlot proposal={proposal} today={today} expired={expired}
      selected={slot?.date === selectedDate && slot?.time === selectedTime}
      online={availability.isOnline} disabled={disabled} checking={checkingHere}
      loading={expanded.isPending || (expired && expanded.isFetching)} error={expanded.isError}
      feedback={feedback?.offerId === offerId && feedback.today === today ? feedback.message : ""}
      onChoose={chooseNext}
      onRetry={() => { setFeedback(null); void refresh({ cancelRefetch: false }); }} />}
    <fieldset className="booking-picker" disabled={disabled}>
      <legend className="form-label">{t("orders.selectDate")}</legend>
      {!offerId ? <p className="booking-picker__message" role="status">{t("availability.chooseService")}</p> : <>
        <AvailabilityCalendar month={month} today={today} selectedDate={selectedDate}
          days={monthUsable ? monthly.data?.days : undefined} loading={monthLoading} disabled={disabled || !monthUsable}
          onMonthChange={changeMonth} onDateChange={value => { cancelShortcut(); onDateChange(value); }} />
        <div className="booking-picker__message" role="status" aria-live="polite" aria-atomic="true">
          {!monthUsable ? t(availability.isOnline ? "availability.monthError" : "availability.offline")
            : monthLoading ? t("availability.loadingMonth")
            : monthly.isFetching ? t("availability.refreshing")
            : !monthly.data?.days.some(day => ["AVAILABLE", "LIMITED"].includes(day.status) && day.date >= today) ? t("availability.emptyMonth")
            : ""}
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
            onPeriodChange={cancelShortcut} onTimeChange={value => { cancelShortcut(); onTimeChange(value); }} disabled={disabled || !usable || dayLoading} label={timeLabel} />
        </section>
      </>}
    </fieldset>
  </>
  );
}
