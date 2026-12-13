import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { getCheckoutHold } from "../api/paymentService";
import { formatPaymentTime } from "../utils/paymentTime";

export default function CheckoutHoldNotice() {
  const { t } = useTranslation();
  const { data } = useQuery({ queryKey: ["checkoutHold"], queryFn: getCheckoutHold });
  return (
    <p className="form-text mb-0">
      {data ? t("payment.holdNotice", { time: formatPaymentTime(data.seconds) }) : t("payment.holdHint")}
    </p>
  );
}
