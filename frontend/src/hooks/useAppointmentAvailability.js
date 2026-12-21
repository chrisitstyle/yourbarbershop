import { useEffect, useSyncExternalStore } from "react";
import { onlineManager, useQuery } from "@tanstack/react-query";
import { getAppointmentAvailability } from "../api/appointmentService";

export default function useAppointmentAvailability(offerId, date) {
  const isOnline = useSyncExternalStore(
    (notify) => onlineManager.subscribe(notify), () => onlineManager.isOnline(), () => true,
  );
  const query = useQuery({
    queryKey: ["appointmentAvailability", Number(offerId), date],
    queryFn: ({ signal }) => getAppointmentAvailability(Number(offerId), date, signal),
    enabled: Boolean(offerId && date),
    staleTime: 0,
    retry: false,
    refetchInterval: 60_000,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: "always",
    refetchOnReconnect: "always",
  });
  const { refetch } = query;
  useEffect(() => {
    function onFocus() {
      if (offerId && date && onlineManager.isOnline() && document.visibilityState === "visible") {
        void refetch({ cancelRefetch: false });
      }
    }
    window.addEventListener("focus", onFocus);
    return () => window.removeEventListener("focus", onFocus);
  }, [offerId, date, refetch]);
  return { ...query, isOnline };
}
