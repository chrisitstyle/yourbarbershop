import { useState } from "react";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { expect, it, vi } from "vitest";
import pl from "../../api/locales/pl.json";
import BookingServiceSelect from "../BookingServiceSelect";

const offers = [
  { idOffer: 1, kind: "Broda", cost: 50, durationMinutes: 15 },
  { idOffer: 2, kind: "Żel do bardzo długich włosów z konsultacją i pielęgnacją", cost: 89.99, durationMinutes: 120 },
];

async function renderField({ initial = "", items = offers, disabled = false } = {}) {
  const i18n = createInstance();
  await i18n.init({ lng: "pl", resources: { pl: {translation: pl} } });
  const submit = vi.fn(event => event.preventDefault());
  function Harness() {
    const [value, setValue] = useState(initial);
    return <form onSubmit={submit} onReset={() => setValue("")}>
      <BookingServiceSelect offers={items} value={value} onChange={setValue} disabled={disabled} />
      <button type="submit">Dalej</button>
    </form>;
  }
  render(<I18nextProvider i18n={i18n}><Harness /></I18nextProvider>);
  const trigger = screen.getByRole("combobox",{name:pl.orders.selectService});
  return { trigger, form: trigger.form, submit, async open() {
    trigger.focus();
    fireEvent.keyDown(trigger,{key:"Enter"});
    return screen.findByRole("listbox");
  }};
}

it("starts empty, validates the required field and exposes one posted value", async () => {
  const {trigger, form, open, submit} = await renderField();
  expect(trigger).toHaveTextContent(pl.orders.selectServicePlaceholder);
  expect(form.querySelectorAll('[name="idOffer"]')).toHaveLength(1);
  act(() => { expect(form.checkValidity()).toBe(false); });
  expect(trigger).toHaveAttribute("aria-invalid","true");
  await waitFor(() => expect(trigger).toHaveFocus());
  expect(screen.getByRole("alert")).toHaveTextContent(pl.orders.selectServiceRequired);
  const list=within(await open());
  const long=list.getByRole("option",{name: label=>label.startsWith(offers[1].kind + " ")});
  expect(long).toHaveAccessibleName(offers[1].kind + " 89,99 zł 120 min");
  fireEvent.keyDown(long,{key:"Enter"});
  expect(trigger).toHaveTextContent(offers[1].kind);
  expect(trigger).toHaveAccessibleDescription("120 min 89,99 zł");
  await waitFor(() => expect(trigger).toHaveFocus());
  expect(new FormData(form).getAll("idOffer")).toEqual(["2"]);
  expect(form.checkValidity()).toBe(true);
  expect(submit).not.toHaveBeenCalled();
  act(() => form.reset());
  expect(trigger).toHaveTextContent(pl.orders.selectServicePlaceholder);
  expect(form.elements.namedItem("idOffer").value).toBe("");
});

it("uses the service name for Polish typeahead and Escape preserves the previous choice", async () => {
  const {trigger, form, open} = await renderField({initial:"1"});
  const list = await open();
  const next = within(list).getByRole("option",{name: label=>label.startsWith(offers[1].kind + " ")});
  const first = within(list).getByRole("option",{name:/^Broda /});
  fireEvent.keyDown(first,{key:"ż"});
  await waitFor(() => expect(next).toHaveFocus());
  fireEvent.keyDown(next,{key:"Escape"});
  await waitFor(() => expect(trigger).toHaveFocus());
  expect(new FormData(form).get("idOffer")).toBe("1");
});

it("disables the control for an empty catalogue", async () => {
  const {trigger, form} = await renderField({items:[]});
  expect(trigger).toBeDisabled();
  expect(screen.getByRole("status")).toHaveTextContent(pl.orders.selectServiceEmpty);
  expect(new FormData(form).has("idOffer")).toBe(false);
});

it("keeps the existing choice visible when booking disables the field", async () => {
  const {trigger, form} = await renderField({initial:"1", disabled:true});
  expect(trigger).toBeDisabled();
  expect(trigger).toHaveTextContent("Broda");
  expect(new FormData(form).has("idOffer")).toBe(false);
});
