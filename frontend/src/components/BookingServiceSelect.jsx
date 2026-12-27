import { useEffect, useId, useRef, useState } from "react";
import * as Select from "@radix-ui/react-select";
import { Check, ChevronDown, ChevronUp, Clock, Tag } from "lucide-react";
import { useTranslation } from "react-i18next";
import "./styles/BookingServiceSelect.css";

export default function BookingServiceSelect({ offers, value, onChange, disabled, menuContainer }) {
  const { t, i18n } = useTranslation();
  const id = useId();
  const trigger = useRef(null);
  const [open, setOpen] = useState(false);
  const [invalid, setInvalid] = useState(false);
  const offer = offers.find(item => String(item.idOffer) === value);
  const unavailable = !offers.length;
  const amount = new Intl.NumberFormat(i18n.resolvedLanguage, { maximumFractionDigits: 2 });
  const price = item => amount.format(item.cost) + " " + t("common.currency");
  const duration = item => item.durationMinutes
    ? t("orders.summary.minutes", { count: item.durationMinutes })
    : "";

  useEffect(() => {
    const form = trigger.current?.form;
    function reset(event) {
      if (event.defaultPrevented) return;
      setInvalid(false);
      setOpen(false);
    }
    form?.addEventListener("reset", reset);
    return () => form?.removeEventListener("reset", reset);
  }, []);

  function handleInvalid(event) {
    if (event.target.name !== "idOffer") return;
    event.preventDefault();
    setInvalid(true);
    trigger.current?.focus();
  }

  return (
    <div className="mb-3 booking-service" onInvalid={handleInvalid}>
      <label id={id + "-label"} htmlFor="selectoffer" className="form-label">{t("orders.selectService")}</label>
      <Select.Root name="idOffer" value={value} required disabled={disabled || unavailable}
        open={open && !disabled && !unavailable} onOpenChange={setOpen}
        onValueChange={next => { setInvalid(false); if (next !== value) onChange(next); }}>
        <Select.Trigger id="selectoffer" ref={trigger} type="button" className="booking-service__trigger"
          aria-invalid={invalid || undefined}
          aria-describedby={invalid ? id + "-error" : offer ? id + "-details" : undefined}>
          <span className="booking-service__value">
            <Select.Value placeholder={t("orders.selectServicePlaceholder")}>{offer?.kind}</Select.Value>
          </span>
          <Select.Icon asChild><ChevronDown size={17} aria-hidden="true" /></Select.Icon>
        </Select.Trigger>
        <Select.Portal container={menuContainer}>
          <Select.Content className="booking-service-menu" position="popper" align="start"
            sideOffset={6} collisionPadding={{ top: 72, right: 8, bottom: 8, left: 8 }}
            aria-labelledby={id + "-label"}>
            <Select.ScrollUpButton className="booking-service-menu__scroll"><ChevronUp size={16} aria-hidden="true" /></Select.ScrollUpButton>
            <Select.Viewport className="booking-service-menu__viewport">
              {offers.map(item => {
                const itemId = id + "-" + item.idOffer;
                const time = duration(item);
                return (
                  <Select.Item key={item.idOffer} value={String(item.idOffer)} textValue={item.kind}
                    aria-labelledby={itemId + "-name " + itemId + "-price" + (time ? " " + itemId + "-duration" : "")}
                    className="booking-service-menu__item">
                    <span id={itemId + "-name"} className="booking-service-menu__name"><Select.ItemText>{item.kind}</Select.ItemText></span>{" "}
                    <span id={itemId + "-price"} className="booking-service-menu__price">{price(item)}</span>{" "}
                    {time && <span id={itemId + "-duration"} className="booking-service-menu__duration">
                      <Clock size={14} aria-hidden="true" />{time}
                    </span>}
                    <span className="booking-service-menu__indicator" aria-hidden="true">
                      <Select.ItemIndicator><Check size={16} /></Select.ItemIndicator>
                    </span>
                  </Select.Item>
                );
              })}
            </Select.Viewport>
            <Select.ScrollDownButton className="booking-service-menu__scroll"><ChevronDown size={16} aria-hidden="true" /></Select.ScrollDownButton>
          </Select.Content>
        </Select.Portal>
      </Select.Root>
      {offer && <div id={id + "-details"} className="order-form__service-details">
        {duration(offer) && <span><Clock size={15} aria-hidden="true" />{duration(offer)}</span>}
        <span><Tag size={15} aria-hidden="true" />{price(offer)}</span>
      </div>}
      {invalid && <p id={id + "-error"} role="alert" className="booking-service__error">{t("orders.selectServiceRequired")}</p>}
      {unavailable && <p className="booking-service__empty" role="status">{t("orders.selectServiceEmpty")}</p>}
    </div>
  );
}
