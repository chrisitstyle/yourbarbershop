import { useEffect, useRef } from "react";
import { onlineManager, useQuery } from "@tanstack/react-query";
import { getMonthlyAppointmentAvailability } from "../api/appointmentService";

export default function useMonthlyAvailability(offerId, month, today, { includeNext = false, poll = true } = {}) {
  const query = useQuery({
    queryKey: includeNext
      ? ["appointmentMonthlyAvailability", Number(offerId), month, "withNext", today]
      : ["appointmentMonthlyAvailability", Number(offerId), month],
    queryFn: ({ signal }) => includeNext
      ? getMonthlyAppointmentAvailability(Number(offerId), month, signal, true)
      : getMonthlyAppointmentAvailability(Number(offerId), month, signal),
    enabled: Boolean(offerId && month),
    staleTime: 60_000,
    gcTime: 600_000,
    retry: false,
    refetchInterval: poll ? 120_000 : false,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: "always",
    refetchOnReconnect: "always",
  });
  const previousDay = useRef(today);
  const { refetch } = query;
  useEffect(() => {
    if (previousDay.current !== today) {
      previousDay.current = today;
      if (!includeNext && offerId && month >= today.slice(0, 7)) void refetch({ cancelRefetch: false });
    }
  }, [today, offerId, month, refetch, includeNext]);
  useEffect(() => {
    function onFocus() {
      if (offerId && month && onlineManager.isOnline() && document.visibilityState === "visible") {
        void refetch({ cancelRefetch: false });
      }
    }
    window.addEventListener("focus", onFocus);
    return () => window.removeEventListener("focus", onFocus);
  }, [offerId, month, refetch]);
  return query;
}
