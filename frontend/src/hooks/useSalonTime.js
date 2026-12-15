import { useCallback, useEffect, useState } from "react";
import { getCurrentDateTime } from "../api/dataParser";

/** Keep Warsaw time current at minute boundaries and when a suspended tab returns. */
export default function useSalonTime() {
  const [now, setNow] = useState(getCurrentDateTime);
  const refresh = useCallback(() => {
    const current = getCurrentDateTime();
    setNow(current);
    return current;
  }, []);

  useEffect(() => {
    let timer;
    function schedule() {
      timer = setTimeout(tick, 60_000 - (Date.now() % 60_000));
    }
    function tick() {
      clearTimeout(timer);
      refresh();
      schedule();
    }
    schedule();
    document.addEventListener("visibilitychange", tick);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", tick);
    };
  }, [refresh]);

  return { now, refresh };
}
