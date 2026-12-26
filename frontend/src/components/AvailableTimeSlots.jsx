import { useId, useRef, useState } from "react";
import { useTranslation } from "react-i18next";

const periods = ["morning", "afternoon", "evening"];
function periodFor(time) {
  return Number(time.slice(0, 2)) < 12 ? "morning" : Number(time.slice(0, 2)) < 16 ? "afternoon" : "evening";
}

export default function AvailableTimeSlots({ slots, selectedTime, onTimeChange, disabled, label, onPeriodChange }) {
  const { t } = useTranslation();
  const id = useId();
  const tabs = useRef([]);
  const [preferred, setPreferred] = useState("morning");
  const groups = periods.map(key => ({ key, slots: slots.filter(slot => periodFor(slot.time) === key) })).filter(group => group.slots.length);
  const active = (selectedTime && groups.find(group => group.key === periodFor(selectedTime)))
    || groups.find(group => group.key === preferred) || groups[0];
  if (active && active.key !== preferred) setPreferred(active.key);
  function selectGroup(group, focus = false) {
    onPeriodChange?.();
    setPreferred(group.key);
    if (selectedTime && periodFor(selectedTime) !== group.key) onTimeChange("");
    if (focus) tabs.current[groups.indexOf(group)]?.focus();
  }
  if (!active) return null;
  return (
    <div className="booking-times">
      {groups.length > 1 && <div role="tablist" aria-label={t("availability.periodLabel")} className="booking-times__tabs">
        {groups.map((group, index) => <button key={group.key} ref={node => { tabs.current[index] = node; }}
          type="button" role="tab" id={`${id}-${group.key}`} aria-controls={`${id}-panel`} aria-selected={active.key === group.key}
          tabIndex={active.key === group.key ? 0 : -1} disabled={disabled}
          onClick={() => selectGroup(group)}
          onKeyDown={event => {
            let target;
            if (event.key === "ArrowRight") target = (index + 1) % groups.length;
            if (event.key === "ArrowLeft") target = (index - 1 + groups.length) % groups.length;
            if (event.key === "Home") target = 0;
            if (event.key === "End") target = groups.length - 1;
            if (target !== undefined) { event.preventDefault(); selectGroup(groups[target], true); }
          }}>
          <span>{t(`availability.period.${group.key}`)}</span><span className="booking-times__count">{group.slots.length}</span>
        </button>)}
      </div>}
      {groups.length === 1 && <p className="booking-times__single">{t(`availability.period.${active.key}`)}</p>}
      <div id={`${id}-panel`} role={groups.length > 1 ? "tabpanel" : "group"}
        aria-labelledby={groups.length > 1 ? `${id}-${active.key}` : undefined}
        aria-label={groups.length === 1 ? label : undefined} className="booking-times__grid">
        {active.slots.map(slot => <button type="button" key={slot.time} disabled={disabled}
          className="booking-times__slot" aria-pressed={selectedTime === slot.time}
          aria-label={`${slot.time} - ${t("availability.available")}`}
          onClick={() => onTimeChange(slot.time)}>{slot.time}</button>)}
      </div>
    </div>
  );
}
