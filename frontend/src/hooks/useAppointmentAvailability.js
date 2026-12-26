import { useEffect, useSyncExternalStore } from "react";
import { onlineManager, useQuery } from "@tanstack/react-query";
import { dailyAvailabilityOptions } from "./bookingAvailabilityQueries";

export default function useAppointmentAvailability(offerId, date, verified) {
  const isOnline = useSyncExternalStore(
    (notify) => onlineManager.subscribe(notify), () => onlineManager.isOnline(), () => true,
  );
  const query = useQuery({
    ...dailyAvailabilityOptions(offerId, date),
    enabled: Boolean(offerId && date),
    staleTime: query => verified?.date === date && verified.offerId === Number(offerId)
      && query.state.data === verified.data ? 5_000 : 0,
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
