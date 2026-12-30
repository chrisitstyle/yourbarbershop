import { useCallback, useEffect, useState } from "react";
import { getCurrentDateTime } from "../api/dataParser";

/** Keep Warsaw time current at minute boundaries and when a suspended tab returns. */
export default function useSalonTime(serverNow) {
  const [now, setNow] = useState(getCurrentDateTime);
  const refresh = useCallback(() => {
    const current = serverNow ? getCurrentDateTime(new Date(serverNow())) : getCurrentDateTime();
    setNow(current);
    return current;
  }, [serverNow]);

  useEffect(() => {
    let timer;
    function schedule() {
      timer = setTimeout(tick, 60_000 - ((serverNow ? serverNow() : Date.now()) % 60_000));
    }
    function tick() {
      clearTimeout(timer);
      refresh();
      schedule();
    }
    tick();
    document.addEventListener("visibilitychange", tick);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", tick);
    };
  }, [refresh, serverNow]);

  return { now, refresh };
}
