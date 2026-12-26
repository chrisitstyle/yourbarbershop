import { useId } from "react";
import { Check, Zap } from "lucide-react";
import { useTranslation } from "react-i18next";
import "./styles/NextAvailableSlot.css";

function dateLabel(date, today, locale, t) {
  if (date === today) return t("availability.next.today");
  const calendar = new Date(today + "T00:00:00Z");
  calendar.setUTCDate(calendar.getUTCDate() + 1);
  if (date === calendar.toISOString().slice(0, 10) && date.slice(0, 4) === today.slice(0, 4)) {
    return t("availability.next.tomorrow");
  }
  return new Intl.DateTimeFormat(locale, {
    weekday: "long", day: "numeric", month: "long", timeZone: "UTC",
    ...(date.slice(0, 4) !== today.slice(0, 4) && { year: "numeric" }),
  }).format(new Date(date + "T00:00:00Z"));
}

export default function NextAvailableSlot({ proposal, today, expired, selected, online, disabled,
  checking, loading, error, feedback, onChoose, onRetry }) {
  const title = useId();
  const { t, i18n } = useTranslation();
  const locale = i18n.resolvedLanguage?.startsWith("pl") ? "pl-PL" : "en-GB";
  const label = key => t("availability.next." + key);
  const slot = proposal?.slot;
  const ready = online && !error && !expired && Boolean(slot);
  const through = proposal?.searchedThrough;
  const message = !online ? t("availability.offline")
    : error ? label("error")
    : loading ? label("loading")
    : expired ? label("lost")
    : through && !slot ? t("availability.next.empty", { date: new Intl.DateTimeFormat(locale,
      { dateStyle: "long", timeZone: "UTC" }).format(new Date(through + "T00:00:00Z")) }) : "";
  const actionable = ready || checking || (online && (error || expired) && !loading);
  const inactive = disabled || checking || (ready && selected);

  return (
    <section className="next-slot" aria-labelledby={title}>
      <Zap className="next-slot__icon" size={19} aria-hidden="true" />
      <div className="next-slot__copy">
        <h3 id={title}>{label("title")}</h3>
        <div role="status" aria-atomic="true">
          {ready && <time dateTime={slot.date + "T" + slot.time} className="next-slot__date">
            {dateLabel(slot.date, today, locale, t)}, {slot.time}
          </time>}
          {message && <p>{message}</p>}
          {checking && <span className="visually-hidden">{label("checking")}</span>}
          {feedback && !expired && <p>{label(feedback)}</p>}
        </div>
      </div>
      {actionable && <button type="button" className="next-slot__action" aria-disabled={inactive}
        onClick={() => { if (!inactive) (ready ? onChoose : onRetry)(); }}>
        {ready && selected && <Check size={16} aria-hidden="true" />}
        {checking ? label("checking") : ready ? label(selected ? "selected" : "choose") : t("availability.retry")}
      </button>}
    </section>
  );
}
