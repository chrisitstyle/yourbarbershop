import { appointmentCalendarKey } from "./appointmentCalendarQueries";
import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getIncident, listIncidents } from "../api/adminIncidentService";
import { ADMIN_REFUND_HISTORY_QUERY_KEY } from "./useAdminRefunds";

const pageSize = 10;
const pollInterval = 30_000;
const inProgress = (incident) => ["REQUESTED", "SUBMITTING", "PENDING"].includes(incident?.refundStatus);
const detailKey = (kind, id) => ["paymentIncident", kind, id];

export function useIncidentList(kind, page, filters) {
  const query = useQuery({
    queryKey: ["paymentIncidents", kind, page, filters],
    queryFn: ({ signal }) => listIncidents(kind, page, pageSize, filters, signal),
    refetchInterval: (q) => kind === "late" && q.state.data?.items.some(inProgress) ? pollInterval : false,
  });
  return { ...query, pages: Math.ceil((query.data?.totalElements ?? 0) / pageSize) };
}

export function useIncident(kind, id, enabled = true) {
  return useQuery({
    queryKey: detailKey(kind, id),
    enabled,
    queryFn: ({ signal }) => getIncident(kind, id, signal),
    refetchInterval: (q) => enabled && kind === "late" && inProgress(q.state.data) ? pollInterval : false,
  });
}

export function useIncidentAction(kind, id, submit) {
  const client = useQueryClient();
  const mutationKey = ["incidentAction", kind, id];
  const pending = useIsMutating({ mutationKey, exact: true }) > 0;
  const mutation = useMutation({
    mutationKey,
    mutationFn: submit,
    retry: false,
    onSuccess: (result) => {
      if (kind === "late") client.setQueryData(detailKey(kind, id), result);
    },
    onSettled: async () => {
      const keys = [detailKey(kind, id), ["paymentIncidents"], ["auditLogs"]];
      if (kind === "late") keys.push(ADMIN_REFUND_HISTORY_QUERY_KEY, ["adminRefundDetails"]);
      else keys.push(["orders"], ["guestOrders"], appointmentCalendarKey);
      await Promise.all(keys.map((queryKey) => client.invalidateQueries({ queryKey })));
    },
  });
  function execute(input) {
    if (!client.isMutating({ mutationKey, exact: true })) mutation.mutate(input);
  }
  return { ...mutation, pending, execute };
}
