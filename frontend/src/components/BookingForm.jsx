import { useState } from "react";
import { useTranslation } from "react-i18next";
import { formatSelectedDateTime } from "../api/dataParser";
import useSalonTime from "../hooks/useSalonTime";
import useOffers from "../hooks/useOffers";
import { getPaymentMethods, isOnlinePayment } from "../utils/paymentMethods";
import CheckoutHoldNotice from "./CheckoutHoldNotice";
import ButtonSpinner from "./common/ButtonSpinner";
import LoadingSpinner from "./common/LoadingSpinner";
import "./styles/OrderForm.css";

const hours = Array.from({ length: 12 }, (_, index) => index + 8);
const minutes = [0, 30];

function TimeSelect({ id, label, options, value, onChange, disabled, isUnavailable }) {
  return (
    <select
      className="form-select"
      id={id}
      value={value}
      onChange={(e) => onChange(Number.parseInt(e.target.value, 10))}
      required
      disabled={disabled}
      aria-label={label}
    >
      {options.map((option) => (
        <option key={option} value={option} disabled={isUnavailable(option)}>
          {String(option).padStart(2, "0")}
        </option>
      ))}
    </select>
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
}) {
  const { t } = useTranslation();
  const { offers = [], isLoading: isLoadingOffers } = useOffers();
  const [selectedOffer, setSelectedOffer] = useState("");
  const [selectedDate, setSelectedDate] = useState("");
  const [selectedHour, setSelectedHour] = useState(8);
  const [selectedMinute, setSelectedMinute] = useState(0);
  const [paymentMethod, setPaymentMethod] = useState("GOTOWKA");

  const { now, refresh } = useSalonTime();
  const visitDate = formatSelectedDateTime(selectedDate, selectedHour, selectedMinute);
  const expired = Boolean(selectedDate) && visitDate <= now;

  function isElapsed(hour, minute) {
    return Boolean(selectedDate) && formatSelectedDateTime(selectedDate, hour, minute) <= now;
  }

  function handleSubmit(e) {
    e.preventDefault();
    if (!selectedDate || visitDate <= refresh()) return;

    onSubmit({
      idOffer: Number(selectedOffer),
      visitDate,
      paymentMethod,
    });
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
        {children}
        <div className="mb-3">
          <label htmlFor="selectoffer" className="form-label">
            {t("orders.selectService")}
          </label>
          <select
            className="form-select"
            id="selectoffer"
            value={selectedOffer}
            onChange={(e) => setSelectedOffer(e.target.value)}
            required
            disabled={isPending}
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
            onChange={(e) => setSelectedDate(e.target.value)}
            min={now.slice(0, 10)}
            required
            disabled={isPending}
          />
        </div>

        <div className="mb-3">
          <label htmlFor="selecthour" className="form-label">
            {timeLabel}
          </label>
          <div className="input-group order-form__time-group">
            <TimeSelect
              id="selecthour"
              label={t("orders.selectHour")}
              options={hours}
              isUnavailable={(hour) => minutes.every((minute) => isElapsed(hour, minute))}
              value={selectedHour}
              onChange={setSelectedHour}
              disabled={isPending}
            />
            <span className="input-group-text" aria-hidden="true">
              :
            </span>
            <TimeSelect
              id="selectminute"
              label={t("orders.selectMinute")}
              options={minutes}
              isUnavailable={(minute) => isElapsed(selectedHour, minute)}
              value={selectedMinute}
              onChange={setSelectedMinute}
              disabled={isPending}
            />
          </div>
        </div>

        {expired && (
          <p role="alert" className="text-danger">
            {t("orders.visitMustBeFuture")}
          </p>
        )}

        <PaymentMethodField
          value={paymentMethod}
          onChange={setPaymentMethod}
          disabled={isPending}
        />

        <ButtonSpinner
          type="submit"
          variant="primary"
          className="order-form__submit d-block mx-auto px-4"
          disabled={expired}
          loading={isPending}
          loadingText={t("orders.registeringOrder")}
        >
          {t("orders.registerBtn")}
        </ButtonSpinner>
        {footer}
      </div>
    </form>
  );
}
