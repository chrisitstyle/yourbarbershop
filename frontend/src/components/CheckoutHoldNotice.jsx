import { useTranslation } from "react-i18next";
import { formatPaymentTime } from "../utils/paymentTime";
import { isOnlinePayment } from "../utils/paymentMethods";

export default function CheckoutHoldNotice({ online, method }) {
  const { t } = useTranslation();
  const { seconds, failed, loading, unavailable, retry } = online;
  const wholeMinutes = seconds % 60 === 0;
  const leadTime = wholeMinutes ? seconds / 60 : seconds;

  return (
    <div id="payment-availability" role="status" aria-live="polite" aria-atomic="true">
      {failed ? (
        <div className="form-text">
          {t("payment.holdError")}{" "}
          <button type="button" className="btn btn-link btn-sm p-0" disabled={loading} onClick={() => retry()}>
            {t("availability.retry")}
          </button>
        </div>
      ) : unavailable && seconds ? (
        <p className="form-text mb-0">
          {t(wholeMinutes ? "payment.leadMinutes" : "payment.leadSeconds", { leadTime })}
        </p>
      ) : isOnlinePayment(method) && (
        <p className="form-text mb-0">{t("payment.holdNotice", { time: formatPaymentTime(seconds) })}</p>
      )}
      {!method && <p className="form-text fw-semibold mb-0">{t("payment.chooseMethod")}</p>}
    </div>
  );
}
