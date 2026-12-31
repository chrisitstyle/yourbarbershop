import ContactInput from "./ContactInput";
import { validateGuestContactLengths } from "../utils/contactValidation";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { Link } from "react-router-dom";
import { createGuestOrder } from "../api/guestOrderService";
import useCreateBooking from "../hooks/useCreateBooking";
import BookingForm from "./BookingForm";

function GuestField({ id, label, value, onChange, type = "text", ...props }) {
  return (
    <div className="col-12 col-sm-6">
      <label htmlFor={id} className="form-label">
        {label}
      </label>
      <ContactInput
        type={type}
        id={id}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        required
        {...props}
      />
    </div>
  );
}

const RegisterOrderWithoutAccForm = ({ onSuccess }) => {
  const { t } = useTranslation();
  const [firstName, setFirstName] = useState("");
  const [lastName, setLastName] = useState("");
  const [phoneNumber, setPhoneNumber] = useState("");
  const [email, setEmail] = useState("");
  const { createBooking, isPending, canRetry, resetAttempt, uncertainBookings, retryBooking } = useCreateBooking({
    createOrder: createGuestOrder,
    queryKeys: [["guestOrders"]],
    onSuccess,
  });

  const contactErrors = validateGuestContactLengths({ firstName, lastName, phone: phoneNumber, email });

  function submitGuestOrder(appointment) {
    return createBooking({
      firstname: firstName,
      lastname: lastName,
      phonenumber: phoneNumber,
      email,
      ...appointment,
    });
  }

  return (
    <BookingForm
      variant="guest"
      hasContactErrors={Object.keys(contactErrors).length > 0}
      timeLabel={t("orders.selectTime")}
      subtitle={t("orders.guestReservation")}
      isPending={isPending}
      uncertainBookings={uncertainBookings}
      onRetryBooking={retryBooking}
      onSelectionChange={resetAttempt}
      canRetry={(appointment) => canRetry({ firstname: firstName, lastname: lastName, phonenumber: phoneNumber, email, ...appointment })}
      onSubmit={submitGuestOrder}
      footer={
        <p className="order-form__account-link text-center text-muted small mt-3 mb-0">
          {t("auth.noAccount")}{" "}
          <Link to="/register" className="text-decoration-none">
            {t("auth.registerLink")}
          </Link>
        </p>
      }
    >
      <div className="row g-3 mb-3">
        <GuestField
          id="firstname"
          error={contactErrors.firstName}
          label={t("auth.firstname")}
          value={firstName}
          onChange={setFirstName}
          autoComplete="given-name"
          disabled={isPending}
        />
        <GuestField
          id="lastname"
          error={contactErrors.lastName}
          label={t("auth.lastname")}
          value={lastName}
          onChange={setLastName}
          autoComplete="family-name"
          disabled={isPending}
        />
      </div>

      <div className="row g-3 mb-4">
        <GuestField
          id="phonenumber"
          error={contactErrors.phone}
          label={t("orders.phoneNumber")}
          type="tel"
          value={phoneNumber}
          onChange={setPhoneNumber}
          autoComplete="tel"
          inputMode="tel"
          disabled={isPending}
        />
        <GuestField
          id="email"
          error={contactErrors.email}
          label={t("auth.email")}
          type="email"
          value={email}
          onChange={setEmail}
          autoComplete="email"
          disabled={isPending}
        />
      </div>

      <hr className="order-form__divider my-4" />
    </BookingForm>
  );
};

export default RegisterOrderWithoutAccForm;
