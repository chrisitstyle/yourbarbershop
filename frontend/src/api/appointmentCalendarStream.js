import { API_BASE_URL } from "./config";
import { getAuthorizationHeaders, refreshAccessToken } from "./httpClient";

// Network chunks may split lines, events and even individual UTF-8 characters.
export async function readCalendarStream(body, onMessage) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) return;
      buffer += decoder.decode(value, { stream: true });
      let delimiter;
      while ((delimiter = /\r?\n\r?\n/.exec(buffer))) {
        const lines = buffer.slice(0, delimiter.index).split(/\r?\n/);
        buffer = buffer.slice(delimiter.index + delimiter[0].length);
        const field = name => lines.filter(line => line.startsWith(name + ":"))
          .map(line => line.slice(name.length + 1).replace(/^ /, "")).join("\n");
        const event = field("event");
        if (event) onMessage(event, field("id"), field("data"));
      }
      if (buffer.length > 65536) throw new Error("Oversized calendar frame");
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export async function openCalendarStream(signal) {
  const url = API_BASE_URL + "/admin/appointments/calendar/stream";
  const request = () => fetch(url, {
    headers: { ...getAuthorizationHeaders(), Accept: "text/event-stream" },
    credentials: "include", cache: "no-store", signal,
  });
  const original = getAuthorizationHeaders().Authorization;
  if (!original) return null;
  let response = await request();
  if (response.status === 401 && !signal.aborted) {
    await response.body?.cancel();
    if (getAuthorizationHeaders().Authorization === original) await refreshAccessToken();
    signal.throwIfAborted();
    response = await request();
  }
  if (response.status === 204) return null;
  if (!response.ok || !response.headers.get("content-type")?.startsWith("text/event-stream")) {
    await response.body?.cancel();
    throw Object.assign(new Error("Calendar stream unavailable"), { status: response.status });
  }
  return response.body;
}
