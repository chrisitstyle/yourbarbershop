import { invalidateAppointmentCalendar } from "../hooks/appointmentCalendarQueries";
import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate, useParams } from "react-router-dom";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Alert } from "react-bootstrap";
import { useTranslation } from "react-i18next";

import { updateOrder } from "../api/orderService";
import { formatSelectedDateTime, getVisitFields } from "../api/dataParser";

import { adminOfferLabel } from "../utils/adminOfferLabel";
import useOffers from "../hooks/useOffers";
import useOrder from "../hooks/useOrder";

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
 * Provides the administrative editing form for registered reservations.
 *
 * Reservation cancellation is intentionally excluded from standard
 * editing and must be performed through the dedicated admin
 * cancellation endpoint.
 */
const EditOrder = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const { id } = useParams();
  const { t } = useTranslation();

  const queryClient = useQueryClient();

  const orderId = Number(id);
  const initialOrderData = location.state?.orderData;

  const {
    data: orderData,
    isLoading: isLoadingOrder,
    error: orderError,
  } = useOrder(orderId, initialOrderData);

  const { offers = [], isLoading: isLoadingOffers } = useOffers();

  const [selectedOffer, setSelectedOffer] = useState("");
  const [selectedDate, setSelectedDate] = useState("");
  const [selectedHour, setSelectedHour] = useState(8);
  const [selectedMinute, setSelectedMinute] = useState(0);
  const [selectedStatus, setSelectedStatus] = useState("");

  const expectedVersion = useRef(null);
  const isFormDirtyRef = useRef(false);

  const { isTerminalOrder, isOfferChangeBlocked, canComplete } =
    getOrderModificationRules(orderData);

  const currentOfferId = orderData?.offer?.idOffer ?? null;

  const currentOfferLabel = orderData?.offer
    ? adminOfferLabel(orderData.offer, t)
    : t("admin.common.none");

  /**
   * Initializes form fields from reservation data.
   *
   * Prevents background query updates from overwriting
   * changes already entered by the administrator.
   */
  useEffect(() => {
    if (!orderData || isFormDirtyRef.current) {
      return;
    }

    expectedVersion.current = orderData.version;
    setSelectedOffer(orderData.offer?.idOffer ?? "snapshot");

    if (orderData.visitDate) {
      const { date, hour, minute } = getVisitFields(orderData.visitDate);
      setSelectedDate(date);
      setSelectedHour(hour);
      setSelectedMinute(minute);
    }

    setSelectedStatus(orderData.orderStatus || "");
  }, [orderData]);

  const handleHourChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedHour(Number.parseInt(event.target.value, 10));
  };

  const handleMinuteChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedMinute(Number.parseInt(event.target.value, 10));
  };

  const handleOfferChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedOffer(event.target.value);
  };

  const handleDateChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedDate(event.target.value);
  };

  const handleStatusChange = (event) => {
    isFormDirtyRef.current = true;
    setSelectedStatus(event.target.value);
  };

  const updateOrderMutation = useMutation({
    mutationFn: (updatedOrder) => updateOrder(orderId, updatedOrder),

    onSuccess: () => {
      queryClient.invalidateQueries({
        queryKey: ["orders"],
      });
      void invalidateAppointmentCalendar(queryClient);

      toast.success(
        t("admin.messages.editSuccess", "Pomyślnie zapisano zmiany."),
      );

      navigate("/adminpanel");
    },

    onError: (error) => {
      console.error("Failed to update registered order:", error);

      const errorMessage = error.response?.data?.code === "APPOINTMENT_STALE" ? t("admin.move.stale") : getErrorMessage(error);

      toast.error(errorMessage || t("admin.messages.editError"));
    },
  });

  /**
   * Validates and submits reservation changes.
   *
   * Cancellation cannot be submitted through the standard
   * order update API.
   */
  const handleSubmit = (event) => {
    event.preventDefault();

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

    updateOrderMutation.mutate({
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

  if (!Number.isInteger(orderId) || orderId <= 0) {
    return (
      <div className="container mt-5 text-center">
        <Alert variant="warning">{t("admin.common.noData")}</Alert>
      </div>
    );
  }

  if (isLoadingOrder) {
    return <LoadingSpinner text={t("admin.common.loadingData")} />;
  }

  if (orderError && !orderData) {
    return (
      <div className="container mt-5 text-center">
        <Alert variant="danger">
          {getErrorMessage(orderError) || t("admin.common.noData")}
        </Alert>
      </div>
    );
  }

  if (!orderData) {
    return (
      <div className="container mt-5 text-center">
        <Alert variant="warning">{t("admin.common.noData")}</Alert>
      </div>
    );
  }

  if (isLoadingOffers && !isOfferChangeBlocked) {
    return <LoadingSpinner text={t("admin.common.loadingData")} />;
  }

  const isFormDisabled = isTerminalOrder || updateOrderMutation.isPending;

  return (
    <div className="container mt-4">
      <div className="row justify-content-center">
        <div className="col-md-5">
          <div className="card card-accent-top">
            <div className="card-header py-3">
              <h5 className="card-title text-center mb-0 fw-semibold">
                {t("admin.orders.editTitle", {
                  id: orderData.idOrder,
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
                {/* Service selection */}
                <div className="mb-3">
                  <label htmlFor="selectOffer" className="form-label">
                    {t("orders.selectService")}
                  </label>

                  {isOfferChangeBlocked ? (
                    <input
                      type="text"
                      className="form-control"
                      id="selectOffer"
                      value={currentOfferLabel}
                      readOnly
                      aria-describedby="selectOfferHelp"
                    />
                  ) : (
                    <select
                      className="form-select"
                      id="selectOffer"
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
                          {adminOfferLabel(offer.idOffer === currentOfferId ? orderData.offer : offer, t)}
                        </option>
                      ))}
                    </select>
                  )}

                  {isOfferChangeBlocked && (
                    <div id="selectOfferHelp" className="form-text">
                      {t("admin.orderRules.offerLocked")}
                    </div>
                  )}
                </div>

                {/* Visit date */}
                <div className="mb-3">
                  <label htmlFor="selectdate" className="form-label">
                    {t("orders.selectDate")}
                  </label>

                  <input
                    type="date"
                    className="form-control"
                    id="selectdate"
                    value={selectedDate}
                    onChange={handleDateChange}
                    required
                    disabled={isFormDisabled}
                  />
                </div>

                {/* Visit time */}
                <div className="mb-3">
                  <label className="form-label">
                    {t("orders.selectTimeFull")}
                  </label>

                  <div className="input-group">
                    <select
                      className="form-select"
                      id="selecthour"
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
                      className="form-select"
                      id="selectminute"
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
                  <label htmlFor="selectstatus" className="form-label">
                    {t("admin.common.status")}
                  </label>

                  {isTerminalOrder ? (
                    <input
                      type="text"
                      className="form-control"
                      id="selectstatus"
                      value={t(`enums.${orderData.orderStatus}`, {
                        defaultValue: orderData.orderStatus,
                      })}
                      readOnly
                      disabled
                    />
                  ) : (
                    <select
                      className="form-select"
                      id="selectstatus"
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
                  loading={updateOrderMutation.isPending}
                  loadingText={t("admin.common.saving")}
                  disabled={isFormDisabled}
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

export default EditOrder;
