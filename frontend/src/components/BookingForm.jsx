import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { formatSelectedDateTime, formatShortDate } from "../api/dataParser";
import BookingDateTimePicker from "./BookingDateTimePicker";
import BookingSummary from "./BookingSummary";
import BookingServiceSelect from "./BookingServiceSelect";
import useOnlinePaymentAvailability from "../hooks/useOnlinePaymentAvailability";
import useSalonTime from "../hooks/useSalonTime";
import useAppointmentAvailability from "../hooks/useAppointmentAvailability";
import useOffers from "../hooks/useOffers";
import { getPaymentMethods, isOnlinePayment } from "../utils/paymentMethods";
import CheckoutHoldNotice from "./CheckoutHoldNotice";
import ButtonSpinner from "./common/ButtonSpinner";
import LoadingSpinner from "./common/LoadingSpinner";
import "./styles/OrderForm.css";

function PaymentMethodField({ value, onChange, disabled, online }) {
  const { t } = useTranslation();
  return (
    <div className="mb-4">
      <label htmlFor="paymentMethod" className="form-label">
        {t("orders.paymentMethod")}
      </label>
      <select
        className="form-select"
        id="paymentMethod"
        aria-describedby="payment-availability"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        required
        disabled={disabled}
      >
        {!value && <option value="" disabled>{t("payment.chooseMethod")}</option>}
        {getPaymentMethods(t).map((method) => (
          <option key={method.value} value={method.value} disabled={online.unavailable && isOnlinePayment(method.value)}>
            {method.label}
          </option>
        ))}
      </select>
      <CheckoutHoldNotice online={online} method={value} />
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
  hasContactErrors = false,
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

  const visitDate = selectedTime ? formatSelectedDateTime(selectedDate, ...selectedTime.split(":").map(Number)) : "";
  const online = useOnlinePaymentAvailability(visitDate);
  const { now, refresh } = useSalonTime(online.serverNow);

  if (online.unavailable && isOnlinePayment(paymentMethod)) {
    setPaymentMethod("");
  }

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

  function handlePaymentRejection(error, requestedVisit) {
    if ((error.status ?? error.response?.status) === 400
        && error.response?.data?.code === "ONLINE_PAYMENT_UNAVAILABLE") {
      online.reject(requestedVisit);
    }
  }

  async function handleSubmit(e) {
    e.preventDefault();
    if (hasContactErrors && !retryAllowed) {
      return;
    }

    if (!paymentMethod || submitting.current || isPending || !selectedTime || !current || visitDate <= refresh()) return;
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
      if (!retryAllowed && isOnlinePayment(paymentMethod) && !online.canPayOnline()) {
        setPaymentMethod("");
        return;
      }
      await onSubmit({ idOffer: Number(selectedOffer), visitDate, paymentMethod });
    } catch (error) {
      handlePaymentRejection(error, visitDate);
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
      onReset={event => {
        if (isPending || checking) { event.preventDefault(); return; }
        change(setSelectedOffer, "");
        setSelectedDate("");
      }}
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
        <BookingServiceSelect offers={offers} value={selectedOffer}
          onChange={value => { if (value !== selectedOffer) change(setSelectedOffer, value); }}
          disabled={isPending || checking} />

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
          availability={availability} now={now} refreshTime={refresh} disabled={isPending || checking} notice={notice} timeLabel={timeLabel} />

        <PaymentMethodField
          online={online}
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
            onClick={() => {
              void onRetryBooking(attempt.signature).catch(error => handlePaymentRejection(error, attempt.data.visitDate));
            }}>
            {t("availability.retryBooking", { date: formatShortDate(attempt.data.visitDate, i18n.resolvedLanguage) })}
          </button>)}
        </div>}

        <ButtonSpinner
          type="submit"
          variant="primary"
          className="order-form__submit d-block mx-auto px-4"
          disabled={(hasContactErrors && !retryAllowed) || !paymentMethod || !selectedTime || expired || !usable || checking || !current}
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
