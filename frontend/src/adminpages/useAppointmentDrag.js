import { useCallback, useEffect, useRef } from "react";
import { useTranslation } from "react-i18next";
import { Temporal } from "temporal-polyfill";
import { moveAvailability } from "../api/appointmentRescheduleService";
import { getCurrentDateTime } from "../api/dataParser";

export function dropStart(view, date, visit) {
  const local = getCurrentDateTime(date);
  return view === "month" ? local.slice(0, 10) + visit.start.slice(10) : local;
}

export default function useAppointmentDrag({ gridRef, preview, period, view, online, onDrag, onDrop, onDenied }) {
  const drag = useRef(null);
  const { t } = useTranslation();

  // FullCalendar appends its fixed drag mirror to body, outside the scrolling grid.
  const scheduleDragFrame = useCallback(() => {
    const state = drag.current;
    if (!state || state.frame || state.stopped || state.cancelled) return;
    state.frame = requestAnimationFrame(() => {
      state.frame = null;
      const grid = gridRef.current;
      if (!grid || state !== drag.current || state.stopped || state.cancelled) return;
      const bounds = grid.getBoundingClientRect();
      const top = bounds.top + grid.clientTop;
      const left = bounds.left + grid.clientLeft;
      const bottom = top + grid.clientHeight;
      const right = left + grid.clientWidth;
      // FullCalendar scrolls the window and its own scrollers, not our outer time grid.
      const { x, y } = state;
      if (view !== "month" && x >= left && x <= right && y >= top && y <= bottom) {
        const edge = 36;
        const delta = Math.max(0, edge - (bottom - y)) - Math.max(0, edge - (y - top));
        if (delta) grid.scrollTop += Math.sign(delta) * Math.ceil(Math.abs(delta) / 8);
      }
      if (!state.invalid) return;
      const mirror = document.querySelector("body > .appointment-calendar-event");
      if (!mirror) return;
      const rect = mirror.getBoundingClientRect();
      const inset = [top - rect.top, rect.right - right,
        rect.bottom - bottom, left - rect.left];
      mirror.style.setProperty("--move-clip", "inset(" + inset.map(n => Math.max(0, n) + "px").join(" ") + ")");
    });
  }, [gridRef, view]);

  useEffect(() => {
    // Firefox may emit a click on the original visit when the mouse is physically
    // released after Escape. Suppress only that gesture, never keyboard activation.
    function clearCancelled() {
      document.removeEventListener("click", suppressClick, true);
      document.removeEventListener("pointerdown", clearCancelled, true);
    }
    function suppressClick(event) {
      clearCancelled();
      if (event.detail > 0) {
        event.preventDefault();
        event.stopPropagation();
      }
    }
    function stop(event) {
      if (event.key !== "Escape" || !drag.current) return;
      drag.current.cancelled = true;
      drag.current.controller.abort();
      preview.current?.setAttribute("hidden", "");
      // End FullCalendar's mouse gesture now. The drop handler always reverts first.
      document.addEventListener("click", suppressClick, true);
      document.addEventListener("pointerdown", clearCancelled, true);
      document.dispatchEvent(new MouseEvent("mouseup", { bubbles: true }));
    }
    function position(event) {
      const node = preview.current;
      if (!drag.current || !node) return;
      drag.current.x = event.clientX;
      drag.current.y = event.clientY;
      scheduleDragFrame();
      node.style.setProperty("left", Math.max(4, Math.min(event.clientX - 100, window.innerWidth - 244)) + "px");
      node.style.setProperty("top", (event.clientY < 96 ? event.clientY + 28 : event.clientY - 88) + "px");
    }
    window.addEventListener("resize", scheduleDragFrame);
    window.addEventListener("scroll", scheduleDragFrame, true);
    document.addEventListener("keydown", stop);
    document.addEventListener("pointermove", position, { passive: true });
    return () => {
      clearCancelled();
      window.removeEventListener("resize", scheduleDragFrame);
      window.removeEventListener("scroll", scheduleDragFrame, true);
      document.removeEventListener("keydown", stop);
      document.removeEventListener("pointermove", position);
      drag.current?.controller.abort();
      if (drag.current && !drag.current.stopped) drag.current.onDrag(false);
      drag.current = null;
    };
  }, [period, online, preview, scheduleDragFrame]);

  function show(state) {
    if (!preview.current || state.stopped || state.cancelled || state !== drag.current) return;
    const node = preview.current;
    const valid = state.starts?.has(state.target);
    node.removeAttribute("hidden");
    state.invalid = Boolean(state.failed || (state.starts && !valid));
    node.setAttribute("data-invalid", String(state.invalid));
    scheduleDragFrame();
    let text = t("admin.appointmentCreation.loading");
    if (state.failed) text = t("admin.move.failed");
    else if (state.starts && state.target) {
      const start = Temporal.PlainDateTime.from(state.target);
      const end = start.add({ minutes: state.duration });
      const until = end.add({ minutes: state.buffer });
      text = state.target.slice(11, 16) + "–" + end.toString().slice(11, 16);
      if (valid && state.buffer) text += " · " + t("admin.appointmentCalendar.bufferUntil", { time: until.toString().slice(11, 16) });
      if (!valid) text += " · " + t("admin.move.unavailable");
    }
    const name = document.createElement("strong");
    name.textContent = state.visit.customerDisplayName;
    node.replaceChildren(name, text);
  }

  return {
    eventDurationEditable: false, eventLongPressDelay: 500, eventDragMinDistance: 6,
    eventDragStart({ event }) {
      const visit = event.extendedProps.appointment;
      const controller = new AbortController();
      const state = { visit, controller, onDrag };
      drag.current = state;
      onDrag(true);
      moveAvailability(visit.id, { from: period.from, to: period.to }, controller.signal).then(result => {
        if (result.version !== visit.version) state.failed = true;
        else {
          state.starts = new Set(result.starts);
          state.duration = result.durationMinutes;
          state.buffer = result.bufferMinutes;
        }
        show(state);
      }).catch(error => {
        if (controller.signal.aborted) return;
        if ([401, 403].includes(error.status)) onDenied();
        state.failed = true;
        show(state);
      });
    },
    eventAllow(span) {
      const state = drag.current;
      if (!state || state.cancelled || !online || (view !== "month" && span.allDay)) return false;
      const target = dropStart(view, span.start, state.visit);
      if (target !== state.target) {
        state.target = target;
        show(state);
      }
      return state.target !== state.visit.start && !state.failed && (!state.starts || state.starts.has(state.target));
    },
    eventDragStop() {
      const state = drag.current;
      if (state) state.stopped = true;
      onDrag(false);
      preview.current?.setAttribute("hidden", "");
      // Keep the drop snapshot through the end of this browser event.
      requestAnimationFrame(() => {
        state?.controller.abort();
        if (drag.current === state) drag.current = null;
      });
    },
    eventDrop(info) {
      const state = drag.current;
      const target = state && dropStart(view, info.event.start, state.visit);
      info.revert();
      if (!state || state.cancelled || state.failed || !online || target === state.visit.start
          || (state.starts && !state.starts.has(target))) return;
      onDrop(state.visit, target, info.el);
    },
  };
}
