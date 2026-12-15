import { act, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import ContactInfo from "../ContactInfo";

vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key) => key }) }));

afterEach(() => vi.useRealTimers());

it.each([
  ["2026-12-21T18:29:59Z", false],
  ["2026-07-04T07:59:59Z", true],
  ["2026-07-04T11:59:59Z", false],
])("changes the open indicator at the Warsaw minute after %s", (instant, open) => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date(instant));
  render(<ContactInfo />);
  const isOpen = () => Boolean(screen.queryByText("contact.info.openNow"));
  expect(isOpen()).toBe(!open);
  act(() => vi.advanceTimersByTime(1000));
  expect(isOpen()).toBe(open);
});
