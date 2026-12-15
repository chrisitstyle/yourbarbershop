import { SALON_TIME_ZONE } from "../api/dataParser";
import { useEffect, useRef, useState } from "react";

import { Button, Spinner } from "react-bootstrap";
import { CreditCard } from "lucide-react";
import { useTranslation } from "react-i18next";
import { Link, useParams } from "react-router-dom";
import { toast } from "sonner";

import { formatPaymentTime } from "../utils/paymentTime";
import { getPaymentLinkStatus, resolvePaymentCheckout } from "../api/paymentService";

import "./styles/payment-link.css";

function secondsLeft(snapshot) {
  return Math.max(0, Math.ceil((snapshot.expiresAt - performance.now()) / 1000));
}

function isPending(status) {
  return status?.paymentStatus === "OCZEKUJE_NA_PLATNOSC" && status.orderStatus !== "ANULOWANE";
}

function PaymentLinkContent({ token }) {
  const { t, i18n } = useTranslation();
  const [snapshot, setSnapshot] = useState(null);
  const [seconds, setSeconds] = useState(0);
  const [statusError, setStatusError] = useState(false);
  const mounted = useRef(false);

  useEffect(() => {
    let active = true;
    mounted.current = true;
    let timer;
    async function refresh() {
      try {
        const data = await getPaymentLinkStatus(token);
        if (!active) return;
        const duration = Date.parse(data.holdUntil) - Date.parse(data.serverTime);
        const current = { ...data, expiresAt: performance.now() + (Number.isFinite(duration) ? duration : 0) };
        setSnapshot(current);
        const initialSeconds = secondsLeft(current);
        setSeconds(initialSeconds);
        if (initialSeconds && isPending(current)) {
          timer = setInterval(() => {
            const remaining = secondsLeft(current);
            setSeconds(remaining);
            if (remaining === 0) {
              clearInterval(timer);
              void refresh();
            }
          }, 1000);
        }
      } catch {
        if (active) setStatusError(true);
      }
    }
    if (token) void refresh();
    return () => {
      active = false;
      mounted.current = false;
      clearInterval(timer);
    };
  }, [token]);

  const pending = isPending(snapshot);
  const canPay = pending && !snapshot.underReview && seconds > 0 && !statusError;

  const [isLoading, setIsLoading] = useState(false);

  const handlePayment = async () => {
    if (!canPay || isLoading || !secondsLeft(snapshot)) {
      return;
    }

    setIsLoading(true);

    try {
      const response = await resolvePaymentCheckout(token);
      const checkoutUrl = response?.checkoutUrl;

      if (!checkoutUrl) {
        throw new Error(t("payment.checkoutUrlError"));
      }

      if (mounted.current && secondsLeft(snapshot) > 0) {
        window.location.assign(checkoutUrl);
      } else {
        setIsLoading(false);
      }
    } catch (error) {
      toast.error(t("payment.errorTitle"), {
        description:
          error?.response?.data?.message ||
          error?.message ||
          t("payment.checkoutRedirectError"),
        duration: 5000,
      });

      setIsLoading(false);
    }
  };

  return (
    <div className="container py-5">
      <div className="row justify-content-center">
        <div className="col-md-9 col-lg-7 col-xl-6">
          <div className="card border-0 shadow-lg overflow-hidden">
            <div className="card-body p-4 p-md-5 text-center">
              <div className="mb-4">
                <div
                  className="
                    d-inline-flex
                    align-items-center
                    justify-content-center
                    rounded-circle
                    bg-body-secondary
                    mb-3
                    payment-link-icon
                  "
                >
                  <CreditCard size={32} aria-hidden="true" />
                </div>

                <div className="mb-2">
                  <span className="badge rounded-pill text-bg-secondary">
                    {t("payment.secureCheckout")}
                  </span>
                </div>

                <h1 className="h3 fw-bold mb-3">{t("payment.retryTitle")}</h1>

                {canPay && <p className="text-body-secondary mb-0">{t("payment.retryDescription")}</p>}
                {pending && snapshot.holdUntil && (
                  <p className="mt-2 mb-0">
                    {t("payment.deadline", {
                      date: new Date(snapshot.holdUntil).toLocaleString(i18n.language, {
                        timeZone: SALON_TIME_ZONE,
                      }),
                    })}
                    <br />
                    {t("payment.remaining")} <span role="timer">{formatPaymentTime(seconds)}</span>
                  </p>
                )}
                {pending && seconds === 0 && <p role="status">{t("payment.deadlinePassed")}</p>}
                {pending && snapshot.underReview && <p role="status">{t("payment.underReview")}</p>}
                {snapshot && !pending && <p role="status">{t(`enums.${snapshot.orderStatus === "ANULOWANE" ? snapshot.orderStatus : snapshot.paymentStatus}`)}</p>}
                {statusError && <p role="alert">{t("payment.statusError")}</p>}
              </div>

              <div className="border rounded-3 bg-body-tertiary p-3 mb-4">
                <p className="small text-body-secondary mb-0">
                  {t("payment.retrySecurityInfo")}
                </p>
              </div>

              <div className="d-grid gap-2">
                <Button
                  variant="dark"
                  size="lg"
                  onClick={handlePayment}
                  disabled={isLoading || !canPay}
                >
                  {isLoading ? (
                    <>
                      <Spinner
                        animation="border"
                        size="sm"
                        className="me-2"
                        aria-hidden="true"
                      />
                      {t("payment.redirecting")}
                    </>
                  ) : (
                    t("payment.continuePayment")
                  )}
                </Button>

                <Button
                  as={Link}
                  to="/"
                  variant="outline-secondary"
                  disabled={isLoading}
                >
                  {t("payment.goHome")}
                </Button>
              </div>

              <p className="small text-body-secondary mt-4 mb-0">
                {t("payment.stripeNotice")}
              </p>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

export default function PaymentLink() {
  const { token } = useParams();
  return <PaymentLinkContent key={token} token={token} />;
}
