import { validateGuestContactLengths } from "../utils/contactValidation";
import { useEffect, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import Offcanvas from "react-bootstrap/Offcanvas";
import { CalendarDays, Plus } from "lucide-react";
import { useTranslation } from "react-i18next";
import { appointmentAccessDenied, createAdminAppointment, getAdminAppointmentAvailability } from "../api/adminAppointmentCreationService";
import useOffers from "../hooks/useOffers";
import { appointmentCalendarKey, liveRefresh } from "../hooks/appointmentCalendarQueries";
import BookingServiceSelect from "../components/BookingServiceSelect";
import BookingSummary from "../components/BookingSummary";
import CalendarAppointmentCustomer from "./CalendarAppointmentCustomer";
import "./styles/CalendarAppointmentCreation.css";

const prefix = "admin.appointmentCreation.";
const emptyGuest = { firstName: "", lastName: "", phone: "", email: "" };

export default function CalendarAppointmentCreateSheet({ show, seed, today, online, userId, onClose, onCreated, onDenied, onExited }) {
  const { t } = useTranslation();
  const label = (name, values) => t(prefix + name, values);
  const retryLabel = t("admin.appointmentCalendar.retry");
  const { offers, isLoading: loadingOffers, error: offersError, refetch: refetchOffers } = useOffers();
  const [type, setType] = useState("REGISTERED");
  const [customer, setCustomer] = useState(null);
  const [guest, setGuest] = useState(emptyGuest);
  const [offerId, setOfferId] = useState("");
  const [date, setDate] = useState(seed.date);
  const [time, setTime] = useState(seed.time ?? "");
  const [notification, setNotification] = useState(null);
  const [error, setError] = useState("");
  const [pending, setPending] = useState(false);
  const [finding, setFinding] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const priorFocus = useRef(null);
  const keepEditing = useRef(null);
  const request = useRef(null);
  const busy = useRef(false);
  const nearest = useRef(null);
  const offer = offers.find((item) => String(item.idOffer) === offerId);
  const guestContact = {
    firstName: guest.firstName.trim(),
    lastName: guest.lastName.trim(),
    phone: guest.phone.trim(),
    email: guest.email?.trim() || null,
  };
  const contactErrors = type === "GUEST" ? validateGuestContactLengths(guestContact) : {};
  const hasEmail = type === "REGISTERED" ? customer?.canNotify : Boolean(guestContact.email);
  const canBook = type === "REGISTERED"
    ? Boolean(customer)
    : Boolean(guestContact.firstName && guestContact.lastName && guestContact.phone)
      && Object.keys(contactErrors).length === 0;
  const enabled = show && online && Boolean(offer && date && date >= today);
  const availability = useQuery({
    ...liveRefresh,
    queryKey: [...appointmentCalendarKey, "creationAvailability", userId, date, offerId],
    queryFn: ({ signal }) => getAdminAppointmentAvailability(date, offerId, signal),
    enabled, gcTime: 0, staleTime: 10_000, retry: false,
  });
  const denied = appointmentAccessDenied(availability.error);
  useEffect(() => { if (denied) onDenied(); }, [denied, onDenied]);
  useEffect(() => () => nearest.current?.abort(), []);
  useEffect(() => {
    if (confirm) keepEditing.current?.focus();
    else if (priorFocus.current) {
      priorFocus.current.focus();
      priorFocus.current = null;
    }
  }, [confirm]);

  const availableSlots = availability.data?.slots?.filter((item) => item.available) ?? [];
  const timeAvailable = availableSlots.some((item) => item.time === time);
  const start = date && time ? date + "T" + time + ":00" : "";
  const canSubmit = enabled && canBook && timeAvailable && !availability.isError && !availability.isFetching;
  const locked = pending || uncertain;
  const [menuContainer, setMenuContainer] = useState(null);

  function change(action) {
    setDirty(true);
    setError("");
    action();
  }

  function close() {
    if (busy.current) return;
    if (confirm) setConfirm(false);
    else if (dirty) {
      priorFocus.current = document.activeElement;
      setConfirm(true);
    } else onClose();
  }

  async function nextTime() {
    const controller = new AbortController();
    nearest.current?.abort();
    nearest.current = controller;
    setError("");
    setFinding(true);
    try {
      const result = await getAdminAppointmentAvailability(date, offerId, controller.signal, true);
      if (controller.signal.aborted) return;
      if (result.nearest) change(() => { setDate(result.nearest.date); setTime(result.nearest.time); });
      else setError("noNearest");
    } catch (failure) {
      if (controller.signal.aborted) return;
      if (appointmentAccessDenied(failure)) onDenied();
      else setError("availabilityError");
    } finally {
      if (!controller.signal.aborted) setFinding(false);
    }
  }

  async function submit(event) {
    event.preventDefault();
    if (busy.current || !online || (!uncertain && !canSubmit)) return;
    let attempt = request.current;
    if (!uncertain) {
      const payload = {
        offerId: Number(offerId), start, sendConfirmation: Boolean(hasEmail && (notification ?? true)),
        customer: type === "REGISTERED" ? { type, userId: customer.id }
          : { type, ...guestContact },
      };
      const signature = JSON.stringify(payload);
      if (attempt?.signature !== signature) attempt = { payload, signature, key: crypto.randomUUID() };
      request.current = attempt;
    }
    busy.current = true;
    setPending(true);
    setError("");
    try {
      onCreated(await createAdminAppointment(attempt.payload, attempt.key));
    } catch (failure) {
      if (appointmentAccessDenied(failure)) onDenied();
      else if (failure.response?.data?.code === "APPOINTMENT_SLOT_TAKEN") {
        setUncertain(false);
        setError("slotTaken");
        void availability.refetch();
      } else if (!failure.status || failure.status >= 500) {
        setUncertain(true);
        setError("uncertain");
      } else {
        setUncertain(false);
        setError(failure.status === 404 ? "unavailableItem" : failure.status === 409 ? "requestConflict" : "saveError");
        if (failure.status === 404) void refetchOffers();
      }
    } finally {
      busy.current = false;
      setPending(false);
    }
  }

  return (
    <Offcanvas show={show} onHide={close} onExited={onExited} placement="end" className="calendar-details-sheet calendar-create-sheet"
      aria-labelledby="calendar-create-title" restoreFocus={false}>
      <Offcanvas.Header closeButton={!pending} closeLabel={t("admin.appointmentCalendar.closeDetails")}>
        <Offcanvas.Title as="h2" id="calendar-create-title">{label("title")}</Offcanvas.Title>
      </Offcanvas.Header>
      <Offcanvas.Body ref={setMenuContainer}>
        {confirm && <section aria-labelledby="calendar-discard-title" className="calendar-create-discard">
          <h3 id="calendar-discard-title">{label("discardTitle")}</h3>
          <p>{label("discardMessage")}</p>
          <div className="calendar-create-actions">
            <button type="button" ref={keepEditing} className="btn btn-outline-secondary" onClick={() => setConfirm(false)}>{label("keepEditing")}</button>
            <button type="button" className="btn btn-outline-danger" onClick={onClose}>{label("discard")}</button>
          </div>
        </section>}
        <form hidden={confirm} onSubmit={submit} className="calendar-create-form" aria-busy={pending}>
          <CalendarAppointmentCustomer type={type} selectType={(value) => change(() => { setType(value); setNotification(null); })}
            customer={customer} selectCustomer={(value) => change(() => { setCustomer(value); setNotification(null); })}
            guest={guest} contactErrors={contactErrors} updateGuest={(patch) => change(() => {
              if ("email" in patch && Boolean(patch.email?.trim()) !== Boolean(guestContact.email)) {
                setNotification(null);
              }
              setGuest({ ...guest, ...patch });
            })} onDenied={onDenied} disabled={locked || !show} />
          <fieldset className="calendar-create-fields" disabled={locked || finding}>
            <legend><CalendarDays size={18} aria-hidden="true" />{label("appointment")}</legend>
            <BookingServiceSelect offers={offers} value={offerId} disabled={locked || finding || loadingOffers}
              menuContainer={menuContainer} onChange={(value) => change(() => setOfferId(value))} />
            {loadingOffers && <p role="status">{label("loading")}</p>}
            {offersError && <p role="alert">{label("offersError")} <button type="button" className="btn btn-sm btn-outline-secondary" onClick={refetchOffers}>{retryLabel}</button></p>}
            <div className="calendar-create-contact">
              <label>{label("date")}
                <input type="date" className="form-control" required min={today} value={date}
                  onChange={(event) => change(() => { setDate(event.target.value); setTime(""); })} />
              </label>
              <label>{label("time")}
                <select className="form-select" required value={time} disabled={!enabled || !availableSlots.length}
                  onChange={(event) => change(() => setTime(event.target.value))}>
                  <option value="">{label("chooseTime")}</option>
                  {time && !timeAvailable && <option value={time} disabled>{time} · {label("unavailableTime")}</option>}
                  {availableSlots.map((item) => <option key={item.time} value={item.time}>{item.time}</option>)}
                </select>
              </label>
            </div>
            {enabled && availability.isFetching && <p role="status">{label("loading")}</p>}
            {enabled && availability.isError && <p role="alert">{label("availabilityError")} <button type="button" className="btn btn-sm btn-outline-secondary" onClick={() => void availability.refetch()}>{retryLabel}</button></p>}
            {enabled && availability.data && !availableSlots.length && <p role="status">{label("noTimes")}</p>}
            <button type="button" className="btn btn-sm btn-outline-secondary" disabled={!enabled} onClick={() => void nextTime()}>
              {finding ? label("loading") : label("nearest")}
            </button>
          </fieldset>
          <label className="calendar-create-checkbox">
            <input type="checkbox" className="form-check-input" checked={Boolean(hasEmail && (notification ?? true))}
              disabled={!hasEmail || locked} onChange={(event) => change(() => setNotification(event.target.checked))} />
            <span>{label("notify")}{!hasEmail && <small>{label("notifyUnavailable")}</small>}</span>
          </label>
          {offer && timeAvailable && start &&
            <BookingSummary offer={offer} visitDate={start} paymentMethod="GOTOWKA" showBuffer />}
          {!online && <p role="status">{t("admin.appointmentCalendar.offline")}</p>}
          {error && <p role="alert">{label(error)}</p>}
          <div className="calendar-create-actions">
            <button type="button" className="btn btn-outline-secondary" onClick={close} disabled={pending}>{label("cancel")}</button>
            <button type="submit" className="btn calendar-create-primary" disabled={pending || !online || (!uncertain && !canSubmit)}>
              <Plus size={16} aria-hidden="true" /> {pending ? label("saving") : uncertain ? retryLabel : label("title")}
            </button>
          </div>
        </form>
      </Offcanvas.Body>
    </Offcanvas>
  );
}
