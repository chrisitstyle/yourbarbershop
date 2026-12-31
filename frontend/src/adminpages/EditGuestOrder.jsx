import ContactInput from "../components/ContactInput";
import { validateGuestContactLengths } from "../utils/contactValidation";
import { invalidateAppointmentCalendar } from "../hooks/appointmentCalendarQueries";
import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate, useParams } from "react-router-dom";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Alert } from "react-bootstrap";
import { useTranslation } from "react-i18next";

import { updateGuestOrder } from "../api/guestOrderService";
import { formatSelectedDateTime, getVisitFields } from "../api/dataParser";

import { adminOfferLabel } from "../utils/adminOfferLabel";
import useOffers from "../hooks/useOffers";
import useGuestOrder from "../hooks/useGuestOrder";

import ButtonSpinner from "../components/common/ButtonSpinner";
import LoadingSpinner from "../components/common/LoadingSpinner";

import { getOrderModificationRules } from "./utils/orderModificationRules";

import "./styles/AdminForms.css";

const EDITABLE_ORDER_STATUSES = ["NOWE", "ZREALIZOWANE"];

/**
 * Extracts a readable error message from an API request failure.
 *
 * @param {Error|object} error - Error returned by the API client.
 * @returns {string|null} Error message or null when unavailable.
 */
const getErrorMessage = (error) => {
  if (typeof error?.data === "string") {
    return error.data;
  }

  return (
    error?.data?.detail ??
    error?.data?.message ??
    error?.data?.error ??
    error?.message ??
    null
  );
};

/**
 * Provides the administrative editing form for guest reservations.
 *
 * Reservation cancellation is intentionally excluded from standard
 * editing and must be performed through the dedicated administrative
 * cancellation endpoint.
 */
const EditGuestOrder = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const { id } = useParams();
  const { t } = useTranslation();

  const queryClient = useQueryClient();

  const guestOrderId = Number(id);
  const initialGuestOrderData = location.state?.guestOrderData;

  const {
    data: guestOrderData,
    isLoading: isLoadingGuestOrder,
    error: guestOrderError,
  } = useGuestOrder(guestOrderId, initialGuestOrderData);

  const { offers = [], isLoading: isLoadingOffers } = useOffers();

  const [firstname, setFirstname] = useState("");
  const [lastname, setLastname] = useState("");
  const [phonenumber, setPhonenumber] = useState("");
  const [email, setEmail] = useState("");

  const [selectedOffer, setSelectedOffer] = useState("");
  const [selectedDate, setSelectedDate] = useState("");
  const [selectedHour, setSelectedHour] = useState(8);
  const [selectedMinute, setSelectedMinute] = useState(0);
  const [selectedStatus, setSelectedStatus] = useState("");

  const expectedVersion = useRef(null);
  const isFormDirtyRef = useRef(false);

  const guestEmail = email?.trim() || null;
  const contactErrors = validateGuestContactLengths({
    firstName: firstname,
    lastName: lastname,
    phone: phonenumber,
    email: guestEmail,
  });
  const hasContactErrors = Object.keys(contactErrors).length > 0;

  const { isTerminalOrder, isOfferChangeBlocked, canComplete } =
    getOrderModificationRules(guestOrderData);

  const currentOfferId = guestOrderData?.offer?.idOffer ?? null;

  const currentOfferLabel = guestOrderData?.offer
    ? adminOfferLabel(guestOrderData.offer, t)
    : t("admin.common.none");

  /**
   * Initializes form fields from guest reservation data.
   *
   * Prevents background query updates from overwriting changes
   * already entered by the administrator.
   */
  useEffect(() => {
    if (!guestOrderData || isFormDirtyRef.current) {
      return;
    }

    setFirstname(guestOrderData.firstname || "");
    setLastname(guestOrderData.lastname || "");
    setPhonenumber(guestOrderData.phonenumber || "");
    setEmail(guestOrderData.email || "");

    expectedVersion.current = guestOrderData.version;
    setSelectedOffer(guestOrderData.offer?.idOffer ?? "snapshot");

    if (guestOrderData.visitDate) {
      const { date, hour, minute } = getVisitFields(guestOrderData.visitDate);
      setSelectedDate(date);
      setSelectedHour(hour);
      setSelectedMinute(minute);
    }

    setSelectedStatus(guestOrderData.orderStatus || "");
  }, [guestOrderData]);

  const handleFirstnameChange = (event) => {
    isFormDirtyRef.current = true;
    setFirstname(event.target.value);
  };

  const handleLastnameChange = (event) => {
    isFormDirtyRef.current = true;
    setLastname(event.target.value);
  };

  const handlePhonenumberChange = (event) => {
    isFormDirtyRef.current = true;
    setPhonenumber(event.target.value);
  };

  const handleEmailChange = (event) => {
    isFormDirtyRef.current = true;
    setEmail(event.target.value);
  };

  const handleOfferChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedOffer(event.target.value);
  };

  const handleDateChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedDate(event.target.value);
  };

  const handleHourChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedHour(Number.parseInt(event.target.value, 10));
  };

  const handleMinuteChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedMinute(Number.parseInt(event.target.value, 10));
  };

  const handleStatusChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedStatus(event.target.value);
  };

  const editGuestOrderMutation = useMutation({
    mutationFn: (updatedGuestOrder) =>
      updateGuestOrder(guestOrderId, updatedGuestOrder),

    onSuccess: () => {
      queryClient.invalidateQueries({
        queryKey: ["guestOrders"],
      });
      void invalidateAppointmentCalendar(queryClient);

      toast.success(
        t("admin.messages.editSuccess", "Pomyślnie zapisano zmiany."),
      );

      navigate("/adminpanel");
    },

    onError: (error) => {
      console.error("Failed to update guest reservation:", error);

      const errorMessage = error.response?.data?.code === "APPOINTMENT_STALE" ? t("admin.move.stale") : getErrorMessage(error);

      toast.error(errorMessage || t("admin.messages.editError"));
    },
  });

  /**
   * Validates and submits guest reservation changes.
   *
   * Standard updates cannot cancel reservations. Cancellation
   * must use the dedicated administrative cancellation endpoint.
   */
  const handleSubmit = (event) => {
    event.preventDefault();

    if (hasContactErrors) {
      return;
    }

    if (isTerminalOrder) {
      toast.error(t("admin.orderRules.terminal"));
      return;
    }

    if (!EDITABLE_ORDER_STATUSES.includes(selectedStatus)) {
      toast.error(t("admin.orderCancellation.cancellationNotAllowed"));
      return;
    }

    if (selectedStatus === "ZREALIZOWANE" && !canComplete) {
      toast.error(t("admin.orderRules.cannotComplete"));
      return;
    }

    const offerIdToSend = Number(
      isOfferChangeBlocked ? currentOfferId : selectedOffer,
    );

    if (currentOfferId != null && (!Number.isInteger(offerIdToSend) || offerIdToSend <= 0)) {
      toast.error(t("admin.orderRules.missingOffer"));
      return;
    }

    editGuestOrderMutation.mutate({
      firstname,
      lastname,
      phonenumber,
      email: guestEmail,
      expectedVersion: expectedVersion.current,
      idOffer: offerIdToSend || null,
      visitDate: formatSelectedDateTime(
        selectedDate,
        selectedHour,
        selectedMinute,
      ),
      orderStatus: selectedStatus,
    });
  };

  if (!Number.isInteger(guestOrderId) || guestOrderId <= 0) {
    return (
      <div className="container mt-5 text-center">
        <Alert variant="warning">{t("admin.common.noData")}</Alert>
      </div>
    );
  }

  if (isLoadingGuestOrder) {
    return <LoadingSpinner text={t("admin.common.loadingData")} />;
  }

  if (guestOrderError && !guestOrderData) {
    return (
      <div className="container mt-5 text-center">
        <Alert variant="danger">
          {getErrorMessage(guestOrderError) || t("admin.common.noData")}
        </Alert>
      </div>
    );
  }

  if (!guestOrderData) {
    return (
      <div className="container mt-5 text-center">
        <Alert variant="warning">{t("admin.common.noData")}</Alert>
      </div>
    );
  }

  if (isLoadingOffers && !isOfferChangeBlocked) {
    return <LoadingSpinner text={t("admin.common.loadingData")} />;
  }

  const isFormDisabled = isTerminalOrder || editGuestOrderMutation.isPending;

  return (
    <div className="container mt-4">
      <div className="row justify-content-center">
        <div className="col-md-6">
          <div className="card card-accent-top">
            <div className="card-header py-3">
              <h5 className="card-title text-center mb-0 fw-semibold">
                {t("admin.guestOrders.editTitle", {
                  id: guestOrderData.idGuestOrder,
                })}
              </h5>
            </div>

            <div className="card-body p-4">
              {isTerminalOrder && (
                <Alert variant="warning">
                  {t("admin.orderRules.terminal")}
                </Alert>
              )}

              {!isTerminalOrder && isOfferChangeBlocked && (
                <Alert variant="info">
                  {t("admin.orderRules.offerLocked")}
                </Alert>
              )}

              <form onSubmit={handleSubmit}>
                {/* Guest personal details */}
                <div className="row g-3 mb-3">
                  <div className="col">
                    <label htmlFor="ego-firstname" className="form-label">
                      {t("auth.firstname")}
                    </label>

                    <ContactInput
                      type="text"
                      id="ego-firstname"
                      error={contactErrors.firstName}
                      value={firstname}
                      onChange={handleFirstnameChange}
                      required
                      disabled={isFormDisabled}
                    />
                  </div>

                  <div className="col">
                    <label htmlFor="ego-lastname" className="form-label">
                      {t("auth.lastname")}
                    </label>

                    <ContactInput
                      type="text"
                      id="ego-lastname"
                      error={contactErrors.lastName}
                      value={lastname}
                      onChange={handleLastnameChange}
                      required
                      disabled={isFormDisabled}
                    />
                  </div>
                </div>

                <div className="row g-3 mb-4">
                  <div className="col">
                    <label htmlFor="ego-phone" className="form-label">
                      {t("orders.phoneNumber")}
                    </label>

                    <ContactInput
                      type="tel"
                      id="ego-phone"
                      error={contactErrors.phone}
                      value={phonenumber}
                      onChange={handlePhonenumberChange}
                      required
                      disabled={isFormDisabled}
                    />
                  </div>

                  <div className="col">
                    <label htmlFor="ego-email" className="form-label">
                      {t("auth.email")}
                    </label>

                    <ContactInput
                      type="email"
                      id="ego-email"
                      error={contactErrors.email}
                      value={email}
                      onChange={handleEmailChange}
                      required={Boolean(guestOrderData.email)}
                      disabled={isFormDisabled}
                    />
                  </div>
                </div>

                <hr className="my-4" />

                {/* Appointment service */}
                <div className="mb-3">
                  <label htmlFor="ego-offer" className="form-label">
                    {t("orders.selectService")}
                  </label>

                  {isOfferChangeBlocked ? (
                    <input
                      type="text"
                      id="ego-offer"
                      className="form-control"
                      value={currentOfferLabel}
                      readOnly
                      aria-describedby="ego-offer-help"
                    />
                  ) : (
                    <select
                      id="ego-offer"
                      className="form-select"
                      value={selectedOffer}
                      onChange={handleOfferChange}
                      required
                      disabled={isFormDisabled}
                    >
                      <option value="" disabled>
                        {t("orders.selectService")}
                      </option>

                      {currentOfferId == null && <option value="snapshot">{currentOfferLabel}</option>}
                      {offers.map((offer) => (
                        <option key={offer.idOffer} value={offer.idOffer}>
                          {adminOfferLabel(offer.idOffer === currentOfferId ? guestOrderData.offer : offer, t)}
                        </option>
                      ))}
                    </select>
                  )}

                  {isOfferChangeBlocked && (
                    <div id="ego-offer-help" className="form-text">
                      {t("admin.orderRules.offerLocked")}
                    </div>
                  )}
                </div>

                {/* Appointment date */}
                <div className="mb-3">
                  <label htmlFor="ego-date" className="form-label">
                    {t("orders.selectDate")}
                  </label>

                  <input
                    type="date"
                    id="ego-date"
                    className="form-control"
                    value={selectedDate}
                    onChange={handleDateChange}
                    required
                    disabled={isFormDisabled}
                  />
                </div>

                {/* Appointment time */}
                <div className="mb-3">
                  <label className="form-label">
                    {t("orders.selectTimeFull")}
                  </label>

                  <div className="input-group">
                    <select
                      id="ego-hour"
                      className="form-select"
                      value={selectedHour}
                      onChange={handleHourChange}
                      required
                      disabled={isFormDisabled}
                      aria-label={t("orders.selectTimeFull")}
                    >
                      {[...new Array(12).keys()].map((hour) => (
                        <option key={hour} value={hour + 8}>
                          {String(hour + 8).padStart(2, "0")}
                        </option>
                      ))}
                    </select>

                    <span className="input-group-text">:</span>

                    <select
                      id="ego-minute"
                      className="form-select"
                      value={selectedMinute}
                      onChange={handleMinuteChange}
                      required
                      disabled={isFormDisabled}
                      aria-label={t("orders.selectTimeFull")}
                    >
                      {Array.from({ length: 12 }, (_, i) => i * 5).map((minute) => (
                        <option key={minute} value={minute}>
                          {String(minute).padStart(2, "0")}
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                {/* Reservation status */}
                <div className="mb-4">
                  <label htmlFor="ego-status" className="form-label">
                    {t("admin.common.status")}
                  </label>

                  {isTerminalOrder ? (
                    <input
                      type="text"
                      id="ego-status"
                      className="form-control"
                      value={t(`enums.${guestOrderData.orderStatus}`, {
                        defaultValue: guestOrderData.orderStatus,
                      })}
                      readOnly
                      disabled
                    />
                  ) : (
                    <select
                      id="ego-status"
                      className="form-select"
                      value={selectedStatus}
                      onChange={handleStatusChange}
                      required
                      disabled={isFormDisabled}
                    >
                      {EDITABLE_ORDER_STATUSES.map((status) => (
                        <option
                          key={status}
                          value={status}
                          disabled={status === "ZREALIZOWANE" && !canComplete}
                        >
                          {t(`enums.${status}`, {
                            defaultValue: status,
                          })}
                        </option>
                      ))}
                    </select>
                  )}

                  {!isTerminalOrder && !canComplete && (
                    <div className="form-text">
                      {t("admin.orderRules.cannotComplete")}
                    </div>
                  )}

                  {!isTerminalOrder && (
                    <div className="form-text">
                      {t("admin.orderCancellation.cancelFromListHint")}
                    </div>
                  )}
                </div>

                <ButtonSpinner
                  type="submit"
                  variant="primary"
                  className="d-block mx-auto px-4"
                  loading={editGuestOrderMutation.isPending}
                  loadingText={t("admin.common.saving")}
                  disabled={isFormDisabled || hasContactErrors}
                >
                  {t("admin.common.save")}
                </ButtonSpinner>
              </form>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};

export default EditGuestOrder;
