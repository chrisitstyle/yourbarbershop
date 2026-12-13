import { useState } from "react";
import { Alert, Button, Modal } from "react-bootstrap";
import { useTranslation } from "react-i18next";
import { refundLatePayment } from "../api/adminIncidentService";
import { useIncident, useIncidentAction } from "../hooks/usePaymentIncidents";
import AdminRefundDetailsModal from "./AdminRefundDetailsModal";
import CheckoutIncidentActions from "./CheckoutIncidentActions";
import IncidentError from "./IncidentError";
import IncidentValue from "./IncidentValue";

const shared = ["reservationId", "reservationType", "paymentMethod", "amount", "detectedAt",
  "paymentStatus", "reservationStatus", "paymentIntentId"];
const fields = {
  checkout: ["idPayment", ...shared, "stripeCheckoutSessionId", "checkoutReviewReason", "attemptCount",
    "checkoutHoldUntil", "checkoutReviewDueAt"],
  late: ["incidentId", "paymentId", ...shared, "handlingStatus", "refundId", "refundStatus",
    "stripeRefundId", "unavailableReason", "reviewReason"],
};
const knownHandling = ["AWAITING_DECISION", "INITIATED", "PROCESSING", "RESOLVED", "NEEDS_REVIEW"];

function IncidentFields({ data, names }) {
  const { t } = useTranslation();
  return <dl>{names.map((field) => <div key={field} className="row py-2 border-bottom">
    <dt className="col-sm-5">{t("admin.incidents.fields." + field)}</dt>
    <dd className="col-sm-7 text-sm-end text-break mb-0"><IncidentValue field={field} incident={data} /></dd>
  </div>)}</dl>;
}

export default function IncidentDetails({ kind, id, onSelectIncident, onClose }) {
  const { t } = useTranslation();
  const [showRefund, setShowRefund] = useState(false);
  const query = useIncident(kind, id, !showRefund);
  const data = query.data;
  const [confirmation, setConfirmation] = useState(null);
  const action = useIncidentAction("late", id, () => refundLatePayment(id));
  const fresh = query.isSuccess && !query.isFetching && !query.isError;
  const enabled = fresh && knownHandling.includes(data?.handlingStatus) && !action.pending;
  const refundAllowed = enabled && data?.refundAvailable === true;
  const recheckAllowed = enabled && data?.recheckAvailable === true;
  function submit() {
    if (confirmation === "refund" ? !refundAllowed : !recheckAllowed) return;
    setConfirmation(null);
    action.execute();
  }
  if (showRefund && data?.refundId) {
    return <AdminRefundDetailsModal show refund={{
      refundId: data.refundId, reservationId: data.reservationId,
      reservationType: data.reservationType === "ORDER" ? "REGISTERED" : "GUEST",
    }} onHide={() => setShowRefund(false)} onOpenIncident={(linkedId) => {
      setShowRefund(false);
      onSelectIncident(linkedId);
    }} />;
  }
  const hide = confirmation ? () => setConfirmation(null) : onClose;
  return <Modal show onHide={hide} centered scrollable size="lg" aria-labelledby="incident-dialog-title">
    <Modal.Header closeButton closeLabel={t("admin.incidents.dismiss")}><Modal.Title id="incident-dialog-title">
      {confirmation ? t("admin.incidents." + confirmation) : t("admin.incidents.detail." + kind, { id })}
    </Modal.Title></Modal.Header>
    <Modal.Body>
      <IncidentError error={query.error} />
      {query.isLoading && <p role="status">{t("admin.common.loadingData")}</p>}
      {data && (confirmation ? <>
        <Alert variant="warning">{t("admin.incidents." + confirmation + "Warning")}</Alert>
        <IncidentFields data={data} names={["reservationId", "paymentMethod", "amount"]} />
      </> : <>
        <IncidentFields data={data} names={fields[kind]} />
        {kind === "checkout" ? <CheckoutIncidentActions incident={data} fresh={fresh} /> : <>
          <IncidentError error={action.error} />
          {action.pending && <p role="status">{t("admin.incidents.wait")}</p>}
          {action.isSuccess && <Alert variant="info" role="status">
            {t("admin.incidents.fields.handlingStatus")} <IncidentValue incident={data} field="handlingStatus" />
            {data.refundStatus && <> · {t("admin.incidents.fields.refundStatus")} <IncidentValue incident={data} field="refundStatus" /></>}
          </Alert>}
          <div className="d-flex flex-wrap gap-2">
            {data.refundAvailable === true && <Button disabled={!refundAllowed}
              onClick={() => setConfirmation("refund")}>{t("admin.incidents.refund")}</Button>}
            {data.recheckAvailable === true && <Button disabled={!recheckAllowed} variant="outline-primary"
              onClick={() => setConfirmation("recheck")}>{t("admin.incidents.recheck")}</Button>}
            {data.refundId != null && <Button variant="outline-secondary"
              onClick={() => setShowRefund(true)}>{t("admin.refundHistory.viewReservationRefund")}</Button>}
          </div>
        </>}
      </>)}
    </Modal.Body>
    <Modal.Footer>
      {confirmation ? <Button variant="danger" disabled={confirmation === "refund" ? !refundAllowed : !recheckAllowed}
        onClick={submit}>{t("admin.incidents.confirm")}</Button>
        : <Button variant="outline-secondary" disabled={query.isFetching}
          onClick={() => query.refetch()}>{t("admin.incidents.refresh")}</Button>}
      <Button variant="secondary" onClick={hide}>{t(confirmation ? "admin.incidents.back" : "admin.refundDetails.close")}</Button>
    </Modal.Footer>
  </Modal>;
}
