import { Alert } from "react-bootstrap";
import { useTranslation } from "react-i18next";

export default function IncidentError({ error }) {
  const { t } = useTranslation();
  if (!error) return null;
  const status = error.status ?? error.response?.status;
  const key = [400, 401, 403, 404, 409, 502, 503].includes(status) ? status : "other";
  return <Alert variant="danger" role="alert">{t("admin.incidents.errors." + key)}</Alert>;
}
