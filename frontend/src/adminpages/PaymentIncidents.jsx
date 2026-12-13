import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import PaginationControl from "../components/common/PaginationControl";
import { useIncidentList } from "../hooks/usePaymentIncidents";
import IncidentFilters from "./IncidentFilters";
import IncidentValue from "./IncidentValue";
import IncidentError from "./IncidentError";
import IncidentDetails from "./IncidentDetails";

const booking = ["reservationId", "reservationType", "reservationStatus"];
const payment = ["amount", "paymentMethod", "paymentStatus"];
const columns = {
  checkout: [["idPayment"], booking, payment, ["checkoutReviewReason", "attemptCount"],
    ["checkoutReviewDueAt", "detectedAt"]],
  late: [["incidentId"], booking, payment, ["detectedAt"], ["handlingStatus"], ["refundStatus"]],
};

function IncidentCell({ row, fields, now }) {
  const { t } = useTranslation();
  const [main, ...details] = fields;
  return <td data-label={t("admin.incidents.fields." + main)}>
    <div>
      <IncidentValue incident={row} field={main} />
      {main === "checkoutReviewDueAt" && Date.parse(row[main]) <= now &&
        <span className="badge text-bg-danger ms-1">{t("admin.incidents.overdue")}</span>}
      {details.map((field) => <div key={field} className="small text-body-secondary mt-1">
        {t("admin.incidents.fields." + field)} · <IncidentValue incident={row} field={field} />
      </div>)}
    </div>
  </td>;
}

export default function PaymentIncidents({ kind, initialIncidentId }) {
  const { t } = useTranslation();
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState({});
  const [selected, setSelected] = useState(initialIncidentId ?? null);
  const query = useIncidentList(kind, page, filters);
  const fields = columns[kind];
  const pages = query.pages;
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    if (kind !== "checkout" || !query.data) return;
    const future = query.data.items.map((row) => Date.parse(row.checkoutReviewDueAt)).filter((date) => date > now);
    if (!future.length) return;
    const delay = Math.min(Math.min(...future) - Date.now(), 2_147_483_647);
    const timer = setTimeout(() => setNow(Date.now()), Math.max(1, delay));
    return () => clearTimeout(timer);
  }, [kind, query.data, now]);
  // A mutation can remove the final entry on the current page.
  if (query.isSuccess && page > Math.max(0, pages - 1)) setPage(Math.max(0, pages - 1));
  return (
    <section>
      <div className="d-flex justify-content-between align-items-center gap-2 mb-3">
        <h2>{t("admin.incidents." + kind)}</h2>
        <button className="btn btn-outline-secondary" disabled={query.isFetching}
          onClick={() => query.refetch()}>{t("admin.incidents.refresh")}</button>
      </div>
      <IncidentFilters kind={kind} onApply={(values) => { setFilters(values); setPage(0); }} />
      <IncidentError error={query.error} />
      {query.isLoading && <p role="status">{t("admin.common.loadingData")}</p>}
      {query.data && <>
        <p>{t("admin.incidents.matches", { count: query.data.totalElements })}</p>
        <div className="rtable-wrap" aria-busy={query.isFetching}>
          <table className="table table-hover align-middle rtable">
            <thead><tr>
              {fields.map(([main]) => <th scope="col" key={main}>{t("admin.incidents.fields." + main)}</th>)}
              <th scope="col">{t("admin.common.action")}</th>
            </tr></thead>
            <tbody>
              {query.data.items.map((row) => {
                const id = kind === "checkout" ? row.idPayment : row.incidentId;
                return <tr key={id}>
                  {fields.map((group) => <IncidentCell key={group[0]} row={row} fields={group} now={now} />)}
                  <td className="rtable-actions"><button className="btn btn-outline-secondary btn-sm"
                    onClick={() => setSelected(id)}>{t("admin.refundHistory.viewDetails")}</button></td>
                </tr>;
              })}
              {!query.data.items.length && <tr><td className="rtable-empty" colSpan={fields.length + 1}>
                {t("admin.common.noResults")}
              </td></tr>}
            </tbody>
          </table>
        </div>
        <PaginationControl currentPage={page + 1} totalPages={pages} onPageChange={(next) => setPage(next - 1)} />
      </>}
      {selected != null && <IncidentDetails key={selected} kind={kind} id={selected} onSelectIncident={setSelected} onClose={() => setSelected(null)} />}
    </section>
  );
}
