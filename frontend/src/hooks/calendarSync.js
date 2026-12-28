import { appointmentCalendarKey } from "./appointmentCalendarQueries";

export function affectedCalendarKey(key, change) {
  const [, type, , rangeOrId, id, date] = key;
  if (type === "details") return id === change.appointmentId;
  if (type === "move" && rangeOrId === change.appointmentId) return true;
  const availability = type === "move" || type === "creationAvailability";
  if (availability && change.change === "PAYMENT_CHANGED") return false;
  const from = type === "move" ? date : rangeOrId;
  const to = availability ? from + "T24:00:00" : key[4] + "T00:00:00";
  return [change.previous, change.current].some(span =>
    span && span.start < to && span.blockedUntil > from + "T00:00:00");
}

// Invalidate immediately, coalesce reads. Cancel superseded fetches even on first load,
// where TanStack's default refetch would otherwise reuse the old in-flight promise.
export function calendarSync(client) {
  const pending = new Set();
  const seen = new Set();
  const own = new Map();
  let timer;
  let dragging = false;

  function flush() {
    timer = undefined;
    if (dragging || !pending.size) return;
    const batch = new Set(pending);
    pending.clear();
    const filters = { type: "active", predicate: query => batch.has(query) && query.state.error?.status !== 404 };
    void client.refetchQueries(filters);
  }

  function schedule(change) {
    for (const query of client.getQueryCache().findAll({ queryKey: appointmentCalendarKey })) {
      if (change && !affectedCalendarKey(query.queryKey, change)) continue;
      if (query.isActive()) {
        if (query.state.fetchStatus === "fetching") void client.cancelQueries({ queryKey: query.queryKey, exact: true });
        pending.add(query);
      }
      query.invalidate();
    }
    if (pending.size && !timer && !dragging) timer = setTimeout(flush, 200);
  }

  return {
    message(id, change) {
      if (!id || !change?.appointmentId || (!change.previous && !change.current)) return schedule();
      if (seen.has(id)) return;
      seen.add(id);
      if (seen.size > 512) seen.delete(seen.values().next().value);
      const key = change.appointmentId + ":" + change.change;
      const result = own.get(key);
      if (result && result.start === change.current?.start && result.version === (change.version ?? 0)) {
        own.delete(key);
        return;
      }
      schedule(change);
    },
    saved(result, moved) {
      own.set(result.id + (moved ? ":RESCHEDULED" : ":CREATED"), { start: result.start, version: result.version ?? 0 });
      if (own.size > 32) own.delete(own.keys().next().value);
      // The success handler performs a fresh range read after the commit.
      for (const query of pending) if (query.queryKey[2] === "ADMIN") pending.delete(query);
    },
    drag(active) {
      dragging = active;
      if (!active && pending.size && !timer) timer = setTimeout(flush, 0);
    },
    resync: () => schedule(),
    pause() {
      clearTimeout(timer);
      timer = undefined;
      pending.clear();
    },
  };
}
