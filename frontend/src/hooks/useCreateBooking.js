import { useRef, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";

export default function useCreateBooking({ createOrder, queryKeys, onSuccess }) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const lastRequest = useRef(null);
  const inFlight = useRef(null);
  // Uncertain requests survive selection changes; each payload retains its own key.
  const uncertain = useRef(new Map());
  const [uncertainBookings, setUncertainBookings] = useState([]);
  function syncUncertain() {
    setUncertainBookings([...uncertain.current.values()].map(({signature, data}) => ({signature, data})));
  }
  function invalidateAvailability(visitDate) {
    return queryClient.invalidateQueries({ predicate: query =>
      (query.queryKey[0] === "appointmentAvailability" && query.queryKey[2] === visitDate.slice(0, 10))
      || (query.queryKey[0] === "appointmentMonthlyAvailability" && query.queryKey[2] === visitDate.slice(0, 7)) });
  }
  const { mutateAsync, isPending } = useMutation({
    mutationFn: ({ data, idempotencyKey }) => createOrder(data, idempotencyKey),
    onSuccess: (response, attempt) => {
      void invalidateAvailability(attempt.data.visitDate);
      uncertain.current.delete(attempt.signature);
      syncUncertain();
      if (lastRequest.current?.signature === attempt.signature) lastRequest.current = null;
      for (const queryKey of queryKeys) {
        queryClient.invalidateQueries({ queryKey }).catch(() => { console.error("Failed to refresh booking data"); });
      }
      if (response?.checkoutUrl) { window.location.href = response.checkoutUrl; return; }
      toast.success(t("orders.successMessage"));
      onSuccess?.(response);
    },
    onError: (error, attempt) => {
      const status = error.status ?? error.response?.status;
      if (status === 409 && error.response?.data?.code === "APPOINTMENT_SLOT_TAKEN") {
        void invalidateAvailability(attempt.data.visitDate);
      }
      if (!status || status >= 500 || (status === 409 && error.response?.data?.code !== "APPOINTMENT_SLOT_TAKEN")) {
        uncertain.current.set(attempt.signature, attempt);
      } else {
        uncertain.current.delete(attempt.signature);
      }
      syncUncertain();
      const message = error?.response?.data || error?.message;
      toast.error(typeof message === "string" && message ? message : t("orders.errorMessage"));
    },
  });
  function execute(attempt) {
    if (inFlight.current) return inFlight.current;
    const request = mutateAsync(attempt).finally(() => { inFlight.current = null; });
    inFlight.current = request;
    return request;
  }
  function createBooking(data) {
    const signature = JSON.stringify(data);
    const previous = uncertain.current.get(signature);
    if (previous) return execute(previous);
    if (lastRequest.current?.signature !== signature) {
      lastRequest.current = { signature, data: structuredClone(data), idempotencyKey: globalThis.crypto.randomUUID() };
    }
    return execute(lastRequest.current);
  }
  return { createBooking, isPending, uncertainBookings,
    retryBooking: signature => {
      const attempt = uncertain.current.get(signature);
      return attempt ? execute(attempt) : Promise.resolve();
    },
    canRetry: data => uncertain.current.has(JSON.stringify(data)),
    resetAttempt: () => { lastRequest.current = null; },
  };
}
