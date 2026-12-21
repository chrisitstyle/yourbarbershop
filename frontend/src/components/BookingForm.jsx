import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { formatSelectedDateTime } from "../api/dataParser";
import useSalonTime from "../hooks/useSalonTime";
import useAppointmentAvailability from "../hooks/useAppointmentAvailability";
import useOffers from "../hooks/useOffers";
import { getPaymentMethods, isOnlinePayment } from "../utils/paymentMethods";
import CheckoutHoldNotice from "./CheckoutHoldNotice";
import ButtonSpinner from "./common/ButtonSpinner";
import LoadingSpinner from "./common/LoadingSpinner";
import "./styles/OrderForm.css";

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
}) {
  const { t } = useTranslation();
  const { offers = [], isLoading: isLoadingOffers } = useOffers();
  const [selectedOffer, setSelectedOffer] = useState("");
  const [selectedDate, setSelectedDate] = useState("");
  const [selectedTime, setSelectedTime] = useState("");
  const [checking, setChecking] = useState(false);
  const [notice, setNotice] = useState("");
  const submitting = useRef(false);
  const availability = useAppointmentAvailability(selectedOffer, selectedDate);
  const [paymentMethod, setPaymentMethod] = useState("GOTOWKA");

  const { now, refresh } = useSalonTime();
  const visitDate = selectedTime ? formatSelectedDateTime(selectedDate, ...selectedTime.split(":").map(Number)) : "";
  const usable = availability.isOnline && !availability.isError && availability.fetchStatus !== "paused" && availability.data;
  const current = usable && availability.data.slots.some((slot) => slot.time === selectedTime && slot.available);
  const retryAllowed = canRetry({ idOffer: Number(selectedOffer), visitDate, paymentMethod });
  const expired = Boolean(selectedTime) && ((!current && !retryAllowed) || visitDate <= now);

  if (selectedTime && expired && !retryAllowed && !checking && !isPending) {
    setSelectedTime("");
    setNotice("stale");
  }

  function change(setter, value) {
    onSelectionChange();
    setter(value);
    setSelectedTime("");
    setNotice("");
  }

  async function handleSubmit(e) {
    e.preventDefault();
    if (submitting.current || isPending || !selectedTime || (!current && !retryAllowed) || visitDate <= refresh()) return;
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
        await availability.refetch();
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
        <div className="mb-3">
          <label htmlFor="selectoffer" className="form-label">
            {t("orders.selectService")}
          </label>
          <select
            className="form-select"
            id="selectoffer"
            value={selectedOffer}
            onChange={(e) => change(setSelectedOffer, e.target.value)}
            required
            disabled={isPending || checking}
          >
            <option value="" disabled>
              {t("orders.selectServicePlaceholder")}
            </option>
            {offers.map((offer) => (
              <option key={offer.idOffer} value={offer.idOffer}>
                {offer.kind} — {offer.cost} {t("common.currency")}
                {offer.durationMinutes && ` · ${offer.durationMinutes} min`}
              </option>
            ))}
          </select>
        </div>

        <div className="mb-3">
          <label htmlFor="selectdate" className="form-label">
            {t("orders.selectDate")}
          </label>
          <input
            type="date"
            className="form-control"
            id="selectdate"
            value={selectedDate}
            onChange={(e) => change(setSelectedDate, e.target.value)}
            min={now.slice(0, 10)}
            required
            disabled={isPending || checking}
          />
        </div>

        <fieldset className="mb-3" disabled={isPending || checking}>
          <legend className="form-label fs-6">{timeLabel}</legend>
          <div role="status" aria-live="polite" aria-atomic="true" className="mb-2">
            {!selectedOffer || !selectedDate ? t("availability.choose")
              : !availability.isOnline || availability.isError || availability.fetchStatus === "paused" || notice === "unavailable" ? t("availability.unavailable")
              : availability.isFetching ? t("availability.loading")
              : availability.data?.closed ? t("availability.closed")
              : !availability.data?.slots.some((slot) => slot.available && `${selectedDate}T${slot.time}:00` > now) ? t("availability.full")
              : expired || notice === "stale" ? t("availability.stale") : t("availability.chooseTime")}
          </div>
          {(availability.isError || notice === "unavailable") && <button type="button" className="btn btn-outline-secondary mb-2"
            onClick={() => { setNotice(""); void availability.refetch(); }}>{t("availability.retry")}</button>}
          <div className="d-flex flex-wrap gap-2" role="group" aria-label={timeLabel}>
            {(availability.data?.slots ?? []).map((slot) => {
              const available = usable && slot.available && `${selectedDate}T${slot.time}:00` > now;
              const selected = selectedTime === slot.time && available;
              return <button key={slot.time} type="button" disabled={!available}
                className={`btn ${selected ? "btn-primary" : available ? "btn-outline-primary" : "btn-outline-secondary text-decoration-line-through"}`}
                aria-pressed={Boolean(selected)}
                aria-label={`${slot.time} - ${t(available ? "availability.available" : "availability.taken")}`}
                onClick={() => { if (slot.time !== selectedTime) onSelectionChange(); setSelectedTime(slot.time); setNotice(""); }}>
                {selected && <span aria-hidden="true">{"\u2713 "}</span>}{slot.time}
              </button>;
            })}
          </div>
        </fieldset>

        <PaymentMethodField
          value={paymentMethod}
          onChange={setPaymentMethod}
          disabled={isPending || checking}
        />

        <ButtonSpinner
          type="submit"
          variant="primary"
          className="order-form__submit d-block mx-auto px-4"
          disabled={!selectedTime || expired || !usable || checking}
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
