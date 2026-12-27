import { useId } from "react";
import { CalendarDays, ClipboardList, Clock, CreditCard, Hourglass, Scissors, Wallet } from "lucide-react";
import { useTranslation } from "react-i18next";
import { getPaymentMethods } from "../utils/paymentMethods";
import "./styles/BookingSummary.css";

export default function BookingSummary({ offer, visitDate, paymentMethod, showBuffer = false }) {
  const titleId = useId();
  const { t, i18n } = useTranslation();
  const { kind, cost, durationMinutes } = offer ?? {};
  if (!kind?.trim() || !Number.isFinite(cost) || cost < 0 ||
      !Number.isInteger(durationMinutes) || durationMinutes <= 0 || !visitDate) return null;

  // Format the Warsaw wall-clock fields on a neutral calendar, matching LocalDateTime.
  const start = new Date(visitDate + "Z");
  if (Number.isNaN(start.getTime()) || start.toISOString().slice(0, 19) !== visitDate) return null;
  const end = new Date(start.getTime());
  end.setUTCMinutes(end.getUTCMinutes() + durationMinutes);

  const buffer = offer.bufferMinutes ?? 0;
  const blockedUntil = new Date(end.getTime() + buffer * 60000);

  const isPolish = i18n.resolvedLanguage?.startsWith("pl");
  const locale = isPolish ? "pl-PL" : "en-US";
  const date = new Intl.DateTimeFormat(locale, {
    weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: "UTC",
  }).format(start);
  const clock = new Intl.DateTimeFormat(locale, {
    hour: "2-digit", minute: "2-digit", hourCycle: "h23", timeZone: "UTC",
  });
  const price = new Intl.NumberFormat(locale, {
    style: "currency", currency: "PLN", currencyDisplay: isPolish ? "symbol" : "code",
    minimumFractionDigits: Number.isInteger(cost) ? 0 : 2,
    maximumFractionDigits: 2,
  }).format(cost);
  const payment = getPaymentMethods(t).find(method => method.value === paymentMethod);
  const PaymentIcon = paymentMethod === "GOTOWKA" ? Wallet : CreditCard;

  return (
    <section className="booking-summary" aria-labelledby={titleId}>
      <h3 id={titleId} className="booking-summary__title">
        {showBuffer && <ClipboardList size={18} aria-hidden="true" />}{t("orders.summary.title")}
      </h3>
      <dl className="booking-summary__details">
        <div>
          <dt className="visually-hidden">{t("orders.summary.service")}</dt>
          <dd className="booking-summary__service"><Scissors aria-hidden="true" />{kind}</dd>
        </div>
        <div>
          <dt className="visually-hidden">{t("orders.summary.date")}</dt>
          <dd><CalendarDays aria-hidden="true" />
            <time className="booking-summary__date" dateTime={visitDate.slice(0, 10)}>{date}</time>
          </dd>
        </div>
        <div>
          <dt className="visually-hidden">{t("orders.summary.time")}</dt>
          <dd><Clock aria-hidden="true" />
            <span>
              <span className="booking-summary__range">
                <time dateTime={visitDate}>{clock.format(start)}</time>–<time dateTime={end.toISOString().slice(0, 19)}>{clock.format(end)}</time>
              </span>{" "}
              <span className="booking-summary__duration">({t("orders.summary.minutes", { count: durationMinutes })})</span>
            </span>
          </dd>
        </div>
        {showBuffer && <div>
          <dt className="visually-hidden">{t("admin.appointmentCalendar.buffer")}</dt>
          <dd><Hourglass aria-hidden="true" />
            <span>{t("admin.appointmentCreation.buffer", { count: buffer, time: clock.format(blockedUntil) })}</span>
          </dd>
        </div>}
        {payment && <div>
          <dt className="visually-hidden">{t("orders.paymentMethod")}</dt>
          <dd><PaymentIcon aria-hidden="true" />{payment.label}</dd>
        </div>}
        <div className="booking-summary__total">
          <dt>{t("orders.summary.total")}</dt>
          <dd>{price}</dd>
        </div>
      </dl>
    </section>
  );
}
