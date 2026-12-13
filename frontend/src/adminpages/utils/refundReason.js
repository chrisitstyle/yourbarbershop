export function refundReasonKey(lateCaptureIncidentId) {
  return lateCaptureIncidentId == null
    ? "admin.refundHistory.reasons.reservationCancellation"
    : "admin.refundHistory.reasons.latePayment";
}
