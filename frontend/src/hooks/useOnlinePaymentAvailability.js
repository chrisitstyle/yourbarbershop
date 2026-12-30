import { useEffect, useMemo, useReducer, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { getCheckoutHold } from "../api/paymentService";
import { getCurrentDateTime } from "../api/dataParser";

async function fetchHold() {
  const { seconds, serverTime } = await getCheckoutHold();
  const serverMs = typeof serverTime === "string" ? Date.parse(serverTime) : NaN;
  if (!Number.isSafeInteger(seconds) || seconds <= 0 || !Number.isFinite(serverMs)) {
    throw new Error("Invalid checkout hold");
  }

  return { seconds, serverMs, receivedAt: performance.now() };
}

// Resolve the offset at the appointment, which may differ from today's Warsaw offset.
function salonInstant(visitDate) {
  const wallTime = Date.parse(visitDate + "Z");
  const warsaw = getCurrentDateTime(new Date(wallTime));
  const offset = Date.parse(warsaw + "Z") - wallTime;
  return wallTime - offset;
}

function onlinePaymentCutoff(visitDate, seconds) {
  return salonInstant(visitDate) - seconds * 1000;
}

export default function useOnlinePaymentAvailability(visitDate) {
  const { data, isError, isFetching, refetch } = useQuery({
    queryKey: ["checkoutHold"],
    queryFn: fetchHold,
    retry: false,
    refetchOnWindowFocus: false,
    gcTime: 0,
  });
  const [rejectedVisit, setRejectedVisit] = useState(null);
  const [, refresh] = useReducer(count => count + 1, 0);
  const serverNow = useMemo(() => data
    ? () => data.serverMs + (performance.now() - data.receivedAt)
    : undefined, [data]);

  const cutoff = useMemo(() => visitDate && data
    ? onlinePaymentCutoff(visitDate, data.seconds)
    : null, [visitDate, data]);

  useEffect(() => {
    if (cutoff === null) return;
    let timer;
    function schedule() {
      const remaining = cutoff - serverNow();
      if (remaining < 0) {
        refresh();
      } else {
        // Equality still permits payment. Long waits exceed the browser timer range.
        timer = setTimeout(schedule, Math.min(Math.floor(remaining) + 1, 2147483647));
      }
    }
    schedule();
    return () => clearTimeout(timer);
  }, [cutoff, serverNow]);

  useEffect(() => {
    function resume() {
      if (document.visibilityState === "visible") {
        refresh();
        void refetch({ cancelRefetch: false });
      }
    }
    document.addEventListener("visibilitychange", resume);
    return () => document.removeEventListener("visibilitychange", resume);
  }, [refetch]);

  function canPayOnline() {
    return Boolean(data && !isError && rejectedVisit !== visitDate &&
      (cutoff === null || serverNow() <= cutoff));
  }

  return {
    seconds: data?.seconds,
    serverNow,
    canPayOnline,
    unavailable: !canPayOnline(),
    failed: isError,
    loading: isFetching && !data,
    retry: refetch,
    reject: setRejectedVisit,
  };
}
