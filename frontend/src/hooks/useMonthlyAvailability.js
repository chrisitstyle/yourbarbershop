import { useEffect, useRef } from "react";
import { onlineManager, useQuery } from "@tanstack/react-query";
import { getMonthlyAppointmentAvailability } from "../api/appointmentService";

export default function useMonthlyAvailability(offerId, month, today) {
  const query = useQuery({
    queryKey: ["appointmentMonthlyAvailability", Number(offerId), month],
    queryFn: ({ signal }) => getMonthlyAppointmentAvailability(Number(offerId), month, signal),
    enabled: Boolean(offerId && month),
    staleTime: 60_000,
    gcTime: 600_000,
    retry: false,
    refetchInterval: 120_000,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: "always",
    refetchOnReconnect: "always",
  });
  const previousDay = useRef(today);
  const { refetch } = query;
  useEffect(() => {
    if (previousDay.current !== today) {
      previousDay.current = today;
      if (offerId && month >= today.slice(0, 7)) void refetch();
    }
  }, [today, offerId, month, refetch]);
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
