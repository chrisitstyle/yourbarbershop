import { useState } from "react";
import { Alert } from "react-bootstrap";
import { useTranslation } from "react-i18next";
import { confirmAbsence, verifySession } from "../api/adminIncidentService";
import { useIncidentAction } from "../hooks/usePaymentIncidents";
import IncidentError from "./IncidentError";

export default function CheckoutIncidentActions({ incident, fresh }) {
  const { t } = useTranslation();
  const id = incident.idPayment;
  const [session, setSession] = useState(incident.stripeCheckoutSessionId ?? "");
  const [supportCase, setSupportCase] = useState("");
  const [acknowledged, setAcknowledged] = useState(false);
  const action = useIncidentAction("checkout", id, async ({ operation, value }) => {
    if (operation === "verify") return verifySession(id, value);
    await confirmAbsence(id, value);
    return "ABSENCE_RECORDED";
  });
  const result = action.data;
  const open = incident.paymentStatus === "OCZEKUJE_NA_PLATNOSC";
  const busy = action.pending || !fresh;
  const knownSession = incident.stripeCheckoutSessionId;
  const sessionId = knownSession || session.trim();
  const verified = result === "TERMINAL" && fresh;
  let outcome = "unknown";
  if (verified && incident.captured && incident.reservationStatus === "ANULOWANE") outcome = "lateCapture";
  else if (verified && incident.paymentStatus === "OPLACONA") outcome = "paid";
  else if ((verified || (result === "ABSENCE_RECORDED" && fresh)) &&
    incident.captured === false && incident.paymentStatus === "WYGASLA" && incident.reservationStatus === "ANULOWANE") outcome = "expired";
  else if (result === "TERMINAL" || result === "ABSENCE_RECORDED") outcome = "terminal";

  return <>
    <IncidentError error={action.error} />
    {action.isSuccess && <Alert role="status" variant={outcome === "unknown" ? "warning" : "info"}>
      {t("admin.incidents.outcomes." + outcome)}
    </Alert>}
    {action.pending && <p role="status">{t("admin.incidents.wait")}</p>}
    {open && <>
      <form className="border-top py-3" onSubmit={(event) => {
        event.preventDefault();
        if (!busy && /^cs_[a-zA-Z0-9_]{1,250}$/.test(sessionId)) action.execute({ operation: "verify", value: sessionId });
      }}>
        <label className="w-100">{t("admin.incidents.fields.stripeCheckoutSessionId")}
          <input required className="form-control" value={knownSession || session} readOnly={!!knownSession}
            maxLength={253} pattern="cs_[a-zA-Z0-9_]{1,250}" onChange={(event) => setSession(event.target.value)} />
        </label>
        <p className="form-text">{t("admin.incidents.verifyHint")}</p>
        <button className="btn btn-primary" disabled={busy || !sessionId}>{t("admin.incidents.verify")}</button>
      </form>
      <form className="border-top pt-3" onSubmit={(event) => {
        event.preventDefault();
        if (!busy && incident.absenceAvailable === true && acknowledged && supportCase.trim()) {
          action.execute({ operation: "absence", value: supportCase.trim() });
          setAcknowledged(false);
        }
      }}>
        <Alert variant="warning">{t("admin.incidents.absenceWarning")}</Alert>
        <fieldset disabled={busy || incident.absenceAvailable !== true}>
          <label className="w-100">{t("admin.incidents.supportCase")}
            <input required maxLength={160} className="form-control" value={supportCase}
              onChange={(event) => setSupportCase(event.target.value)} />
          </label>
          <label className="form-check my-3"><input type="checkbox" required className="form-check-input"
            checked={acknowledged} onChange={(event) => setAcknowledged(event.target.checked)} />
            {t("admin.incidents.evidence")}
          </label>
          <button className="btn btn-danger" disabled={!acknowledged || !supportCase.trim()}>
            {t("admin.incidents.confirmAbsence")}
          </button>
        </fieldset>
        {incident.absenceAvailable !== true && <p className="form-text">{t("admin.incidents.absenceUnavailable")}</p>}
      </form>
    </>}
  </>;
}
