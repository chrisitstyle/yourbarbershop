import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { Clock, Tag } from "lucide-react";
import { formatSelectedDateTime, formatShortDate } from "../api/dataParser";
import BookingDateTimePicker from "./BookingDateTimePicker";
import BookingSummary from "./BookingSummary";
import useSalonTime from "../hooks/useSalonTime";
import useAppointmentAvailability from "../hooks/useAppointmentAvailability";
import useOffers from "../hooks/useOffers";
import { getPaymentMethods, isOnlinePayment } from "../utils/paymentMethods";
import CheckoutHoldNotice from "./CheckoutHoldNotice";
import ButtonSpinner from "./common/ButtonSpinner";
import LoadingSpinner from "./common/LoadingSpinner";
import "./styles/OrderForm.css";

function ServiceField({ offers, offer, value, onChange, disabled }) {
  const { t, i18n } = useTranslation();
  const amount = new Intl.NumberFormat(i18n.resolvedLanguage, { maximumFractionDigits: 2 });
  const price = item => amount.format(item.cost) + " " + t("common.currency");
  const duration = item => item.durationMinutes
    ? t("orders.summary.minutes", { count: item.durationMinutes })
    : "";

  return (
    <div className="mb-3 order-form__service-field">
      <label htmlFor="selectoffer" className="form-label">{t("orders.selectService")}</label>
      <div className="order-form__service-control">
        <select
          className={offer ? "form-select order-form__service-select--selected" : "form-select"}
          id="selectoffer"
          value={value}
          onChange={event => onChange(event.target.value)}
          required
          disabled={disabled}
        >
          <option value="" disabled>{t("orders.selectServicePlaceholder")}</option>
          {offers.map(item => (
            <option key={item.idOffer} value={item.idOffer}>
              {[price(item), duration(item)].filter(Boolean).join(" · ")} — {item.kind}
            </option>
          ))}
        </select>
        {offer && <span className="order-form__service-label" aria-hidden="true">{offer.kind}</span>}
      </div>
      {offer && <div className="order-form__service-details" aria-hidden="true">
        {duration(offer) && <span><Clock size={15} aria-hidden="true" />{duration(offer)}</span>}
        <span><Tag size={15} aria-hidden="true" />{price(offer)}</span>
      </div>}
    </div>
  );
}

function PaymentMethodField({ value, onChange, disabled }) {
  const { t } = useTranslation();
  return (
    <div className="mb-4">
      <label htmlFor="paymentMethod" className="form-label">
        {t("orders.paymentMethod")}
      </label>
      <select
        className="form-select"
        id="paymentMethod"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        required
        disabled={disabled}
      >
        {getPaymentMethods(t).map((method) => (
          <option key={method.value} value={method.value}>
            {method.label}
          </option>
        ))}
      </select>
      {isOnlinePayment(value) && <CheckoutHoldNotice />}
    </div>
  );
}

export default function BookingForm({
  variant,
  timeLabel,
  subtitle,
  children,
  footer,
  isPending,
  onSubmit,
  canRetry = () => false,
  onSelectionChange = () => {},
  uncertainBookings = [],
  onRetryBooking,
}) {
  const { t, i18n } = useTranslation();
  const { offers = [], isLoading: isLoadingOffers } = useOffers();
  const [selectedOffer, setSelectedOffer] = useState("");
  const [selectedDate, setSelectedDate] = useState("");
  const [selectedTime, setSelectedTime] = useState("");
  const [checking, setChecking] = useState(false);
  const [notice, setNotice] = useState("");
  const submitting = useRef(false);
  const [verified, setVerified] = useState(null);
  const availability = useAppointmentAvailability(selectedOffer, selectedDate, verified);
  const [paymentMethod, setPaymentMethod] = useState("GOTOWKA");

  const { now, refresh } = useSalonTime();
  const visitDate = selectedTime ? formatSelectedDateTime(selectedDate, ...selectedTime.split(":").map(Number)) : "";
  const usable = availability.isOnline && !availability.isError && availability.fetchStatus !== "paused" && availability.data;
  const current = usable && availability.data.slots.some((slot) => slot.time === selectedTime && slot.available);
  const retryAllowed = canRetry({ idOffer: Number(selectedOffer), visitDate, paymentMethod });
  const expired = Boolean(selectedTime) && (!current || visitDate <= now);
  const offer = offers.find(item => String(item.idOffer) === selectedOffer);

  if (selectedTime && expired && !checking && !isPending) {
    setSelectedTime("");
    setNotice("stale");
  }

  if (selectedDate && selectedDate < now.slice(0, 10) && !checking && !isPending) {
    setSelectedDate("");
    setSelectedTime("");
    setNotice("stale");
  }

  function change(setter, value) {
    onSelectionChange();
    setVerified(null);
    setter(value);
    setSelectedTime("");
    setNotice("");
  }

  async function handleSubmit(e) {
    e.preventDefault();
    if (submitting.current || isPending || !selectedTime || !current || visitDate <= refresh()) return;
    submitting.current = true;
    setChecking(true);
    try {
      const result = await availability.refetch();
      if (result.isError || result.fetchStatus === "paused") {
        return;
      }
      if ((!retryAllowed && !result.data?.slots.some((slot) => slot.time === selectedTime && slot.available)) || visitDate <= refresh()) {
        setSelectedTime("");
        setNotice("stale");
        return;
      }
      await onSubmit({ idOffer: Number(selectedOffer), visitDate, paymentMethod });
    } catch (error) {
      if ((error.status ?? error.response?.status) === 409
          && error.response?.data?.code === "APPOINTMENT_SLOT_TAKEN") {
        setSelectedTime("");
        setNotice("stale");

      }
    } finally {
      setChecking(false);
      submitting.current = false;
    }
  }

  if (isLoadingOffers) {
    return <LoadingSpinner text={t("orders.loadingServices")} />;
  }

  return (
    <form
      className={`order-form order-form--${variant} card card-accent-top`}
      onSubmit={handleSubmit}
    >
      <div className="card-header order-form__header py-3">
        <h2 className="card-title order-form__title text-center mb-0 fw-semibold">
          {t("orders.bookAppointment")}
        </h2>
        {subtitle && (
          <p className="order-form__subtitle text-center text-muted small mb-0 mt-1">
            {subtitle}
          </p>
        )}
      </div>

      <div className="card-body order-form__body p-4">
        <fieldset disabled={isPending || checking} className="border-0 p-0">{children}</fieldset>
        <ServiceField offers={offers} offer={offer} value={selectedOffer}
          onChange={value => change(setSelectedOffer, value)} disabled={isPending || checking} />

        <BookingDateTimePicker offerId={selectedOffer} selectedDate={selectedDate} selectedTime={selectedTime}
          onDateChange={value => change(setSelectedDate, value)}
          onVerifiedSelection={(date, time, data) => {
            if (date !== selectedDate || time !== selectedTime) onSelectionChange();
            setVerified({ offerId: Number(selectedOffer), date, data });
            setSelectedDate(date);
            setSelectedTime(time);
            setNotice("");
          }}
          onTimeChange={value => { if (value !== selectedTime) onSelectionChange(); setSelectedTime(value); setNotice(""); }}
          availability={availability} now={now} disabled={isPending || checking} notice={notice} timeLabel={timeLabel} />

        <PaymentMethodField
          value={paymentMethod}
          onChange={setPaymentMethod}
          disabled={isPending || checking}
        />

        {selectedOffer && selectedDate && selectedTime && !expired && (
          <BookingSummary offer={offer} visitDate={visitDate} paymentMethod={paymentMethod} />
        )}

        {uncertainBookings.length > 0 && <div className="booking-recovery" role="status">
          <p>{t("availability.uncertainBooking")}</p>
          {uncertainBookings.map(attempt => <button key={attempt.signature} type="button" disabled={isPending || checking || !availability.isOnline}
            onClick={() => { void onRetryBooking(attempt.signature).catch(() => {}); }}>
            {t("availability.retryBooking", { date: formatShortDate(attempt.data.visitDate, i18n.resolvedLanguage) })}
          </button>)}
        </div>}

        <ButtonSpinner
          type="submit"
          variant="primary"
          className="order-form__submit d-block mx-auto px-4"
          disabled={!selectedTime || expired || !usable || checking || !current}
          loading={isPending || checking}
          loadingText={t("orders.registeringOrder")}
        >
          {t("orders.registerBtn")}
        </ButtonSpinner>
        {footer}
      </div>
    </form>
  );
}
