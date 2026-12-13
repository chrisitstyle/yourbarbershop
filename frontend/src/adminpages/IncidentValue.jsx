import { useTranslation } from "react-i18next";
import StatusBadge from "../components/common/StatusBadge";

const dateFields = new Set(["detectedAt", "checkoutReviewDueAt", "checkoutHoldUntil"]);
const enumFields = new Set(["reservationType", "paymentMethod", "paymentStatus", "reservationStatus", "handlingStatus"]);
const reasonFields = new Set(["reviewReason", "unavailableReason", "checkoutReviewReason"]);

export default function IncidentValue({ incident, field }) {
  const { t, i18n } = useTranslation();
  const value = incident[field];
  if (value == null || value === "") return "—";
  if (enumFields.has(field)) return <StatusBadge value={value} />;
  if (field === "refundStatus") {
    return t("admin.orderCancellation.refundStatuses." + value, { defaultValue: value });
  }
  if (reasonFields.has(field)) {
    if (value.startsWith("REFUND_")) {
      const status = "admin.orderCancellation.refundStatuses." + value.slice(7);
      if (i18n.exists(status)) return t("admin.incidents.refundState", { status: t(status) });
    }
    const reason = "admin.incidents.reasons." + value;
    return /^[A-Z_]+$/.test(value) && i18n.exists(reason) ? t(reason) : t("admin.incidents.unknownReason");
  }
  const locale = i18n.resolvedLanguage?.startsWith("en") ? "en-GB" : "pl-PL";
  if (dateFields.has(field)) {
    const date = new Date(value);
    if (!Number.isFinite(date.getTime())) return "—";
    return <time dateTime={value}>{new Intl.DateTimeFormat(locale, {
      dateStyle: "medium", timeStyle: "short",
    }).format(date)}</time>;
  }
  if (field === "amount") {
    if (!/^[A-Z]{3}$/i.test(incident.currency ?? "") || !Number.isFinite(Number(value))) return "—";
    return new Intl.NumberFormat(locale, { style: "currency", currency: incident.currency }).format(value);
  }
  return String(value);
}
