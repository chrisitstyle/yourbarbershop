import { useEffect, useMemo, useState } from "react";
import { onlineManager, useQueryClient } from "@tanstack/react-query";
import { openCalendarStream, readCalendarStream } from "../api/appointmentCalendarStream";
import { calendarSync } from "./calendarSync";

export function subscribeCalendar(sync, status, denied) {
  let stopped = false;
  let pollingOnly = false;
  let failures = 0;
  let connection;
  let retry;
  let watchdog;
  let initial;
  let interval;

  const active = () => !stopped && !document.hidden && onlineManager.isOnline();
  function refresh(live) {
    clearTimeout(initial);
    clearInterval(interval);
    // Also mark fresh cached ranges stale before the first observer is enabled.
    sync.resync();
    interval = setInterval(sync.resync, live ? 300_000 : 60_000);
    status(live ? "live" : "polling");
  }

  function pause() {
    connection?.abort();
    connection = undefined;
    clearTimeout(initial);
    clearTimeout(retry);
    clearTimeout(watchdog);
    clearInterval(interval);
    interval = undefined;
    sync.pause();
  }

  async function connect() {
    if (!active()) return;
    if (pollingOnly) return refresh(false);
    const controller = new AbortController();
    connection = controller;
    const watch = () => {
      clearTimeout(watchdog);
      watchdog = setTimeout(() => controller.abort(), 45_000);
    };
    watch();
    let ready = false;
    try {
      const body = await openCalendarStream(controller.signal);
      if (connection !== controller) return;
      if (!body) {
        clearTimeout(watchdog);
        pollingOnly = true;
        refresh(false);
        return;
      }
      await readCalendarStream(body, (event, id, data) => {
        if (connection !== controller || controller.signal.aborted) return;
        watch();
        if (event === "ready") {
          failures = 0;
          ready = true;
          refresh(true);
        } else if (event === "appointment-changed") sync.message(id, JSON.parse(data));
        else if (event === "resync") sync.resync();
      });
    } catch (error) {
      if (connection !== controller) return;
      if (error.status === 401 || error.status === 403) {
        stopped = true;
        pause();
        denied();
        return;
      }
    }
    if (connection !== controller || !active()) return;
    controller.abort();
    clearTimeout(watchdog);
    if (!interval) refresh(false);
    else if (ready) {
      clearInterval(interval);
      interval = setInterval(sync.resync, 60_000);
    }
    failures++;
    status(failures < 3 ? "reconnecting" : "polling");
    const backoff = [1, 2, 4, 8, 15, 30][Math.min(5, failures - 1)];
    retry = setTimeout(connect, backoff * (850 + Math.random() * 300));
  }

  function resume() {
    pause();
    if (!active()) return;
    if (!pollingOnly) {
      status("reconnecting");
      // Subscribe before the first snapshot. If the handshake stalls, allow REST
      // after two seconds and reconcile once more when ready eventually arrives.
      initial = setTimeout(() => refresh(false), 2000);
    }
    void connect();
  }
  const unsubscribe = onlineManager.subscribe(resume);
  document.addEventListener("visibilitychange", resume);
  resume();
  return () => {
    stopped = true;
    unsubscribe();
    document.removeEventListener("visibilitychange", resume);
    pause();
  };
}

export default function useAppointmentCalendarLiveUpdates(enabled, online, denied) {
  const client = useQueryClient();
  const sync = useMemo(() => calendarSync(client), [client]);
  const [state, setState] = useState({ status: "reconnecting", ready: false });
  useEffect(() => {
    if (!enabled) return;
    return subscribeCalendar(sync, status => {
      setState(previous => {
        const ready = previous.ready || status !== "reconnecting";
        return { status, ready };
      });
    }, denied);
  }, [enabled, sync, denied]);
  return { sync, status: online ? state.status : "offline", ready: state.ready };
}
