import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { MemoryRouter } from "react-router-dom";
import { toast } from "sonner";
import UsersTable from "../../adminpages/UsersTable";
import { apiRequest, clearAccessToken } from "../../api/httpClient";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";

vi.mock("sonner", () => ({ toast: { success: vi.fn() } }));

const subject = "Zażółć 😀";
const message = "First line\nSecond line";

async function openForm(language = "en") {
  const translations = language === "en" ? en : pl;
  const i18n = createInstance();
  await i18n.init({ lng: language, resources: { [language]: { translation: translations } } });
  const client = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity } } });
  client.setQueryData(["users"], [
    { idUser: 1, email: "first@example.org" },
    { idUser: 2, email: "second@example.org" },
  ]);

  render(
    <MemoryRouter>
      <QueryClientProvider client={client}>
        <I18nextProvider i18n={i18n}>
          <UsersTable />
        </I18nextProvider>
      </QueryClientProvider>
    </MemoryRouter>,
  );

  const openers = screen.getAllByTitle(translations.admin.common.sendEmail);
  fireEvent.click(openers[0]);
  const [recipient, subjectInput, messageInput] = within(screen.getByRole("dialog")).getAllByRole("textbox");
  const submit = screen.getByRole("button", { name: translations.admin.emailModal.send });
  return { recipient, subjectInput, messageInput, submit, openers };
}

function fillDraft({ subjectInput, messageInput }) {
  fireEvent.change(subjectInput, { target: { value: subject } });
  fireEvent.change(messageInput, { target: { value: message } });
}

describe("admin email submission", () => {
  beforeEach(() => {
    vi.stubGlobal("fetch", vi.fn());
  });

  afterEach(() => {
    cleanup();
    clearAccessToken();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.clearAllMocks();
  });

  it.each([en, pl])("links required errors and rejects multiline subject paste ($admin.emailModal.title)", async (translations) => {
    const form = await openForm(translations === en ? "en" : "pl");
    expect(form.recipient).toHaveAttribute("readonly");
    fireEvent.click(form.submit);
    expect(form.subjectInput).toHaveAccessibleDescription(translations.admin.emailModal.required);
    expect(form.messageInput).toHaveAccessibleDescription(expect.stringContaining(translations.admin.emailModal.required));
    fillDraft(form);
    expect(fireEvent.paste(form.subjectInput, {
      clipboardData: { getData: () => "Bad\r\nHeader" },
    })).toBe(false);
    expect(form.subjectInput).toHaveAccessibleDescription(translations.admin.emailModal.invalidSubject);
    fireEvent.click(form.submit);
    expect(form.subjectInput).toHaveValue(subject);
    expect(form.subjectInput).toHaveFocus();
    expect(fetch).not.toHaveBeenCalled();
  });

  it("locks simultaneous click and keyboard submits and clears the draft on success", async () => {
    const form = await openForm();
    fillDraft(form);
    const pending = Promise.withResolvers();
    fetch.mockReturnValueOnce(pending.promise);
    act(() => {
      fireEvent.click(form.submit);
      fireEvent.submit(form.submit.form);
      fireEvent.click(form.submit);
    });
    await waitFor(() => expect(form.submit).toBeDisabled());
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({ to: form.recipient.value, subject, message });
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    pending.resolve(new Response(null, { status: 200 }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(toast.success).toHaveBeenCalledWith(en.admin.messages.emailSentSuccess);
    fireEvent.click(form.openers[1]);
    expect(within(screen.getByRole("dialog")).getAllByRole("textbox").map((input) => input.value)).toEqual(["second@example.org", "", ""]);
  });

  it.each([
    [400, { message: "SMTP" }, "invalidField", "messageInput"],
    [400, { subject: "SMTP" }, "invalidField", "subjectInput"],
    [400, { to: "SMTP" }, "invalidField", "recipient"],
    [400, { status: "BAD_REQUEST", timestamp: "2026-03-02", message: "SMTP" }, "blocked", "recipient"],
    [403, {}, "forbidden"],
    [502, { message: "SMTP" }, "uncertain"],
    [0, {}, "uncertain"],
  ])("preserves the draft for %i %j", async (status, data, translation, field) => {
    const form = await openForm();
    fillDraft(form);
    if (status) {
      fetch.mockResolvedValueOnce(Response.json(data, { status }));
    } else {
      fetch.mockRejectedValueOnce(new TypeError("SMTP"));
    }
    fireEvent.click(form.submit);
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(en.admin.emailModal[translation]);
    if (field) {
      expect(form[field]).toHaveAccessibleDescription(expect.stringContaining(alert.textContent));
    }
    expect(screen.queryByText(/SMTP/)).toBeNull();
    expect(form.subjectInput).toHaveValue(subject);
    expect(form.messageInput).toHaveValue(message);
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it.each([true, false])("retries only after successful authentication refresh (%s)", async (success) => {
    const form = await openForm();
    fillDraft(form);
    fetch.mockResolvedValueOnce(Response.json({}, { status: 401 }))
      .mockResolvedValueOnce(Response.json({ accessToken: "fresh" }, { status: success ? 200 : 401 }))
      .mockResolvedValueOnce(new Response(null, { status: 200 }));
    fireEvent.click(form.submit);
    if (success) {
      await waitFor(() => expect(toast.success).toHaveBeenCalledTimes(1));
      expect(fetch.mock.calls[2][1].body).toBe(fetch.mock.calls[0][1].body);
    } else {
      expect(await screen.findByRole("alert")).toHaveTextContent(en.admin.emailModal.unauthorized);
    }
    expect(fetch.mock.calls[1][0]).toMatch(/auth\/refresh$/);
    expect(fetch).toHaveBeenCalledTimes(success ? 3 : 2);
  });

  it("skips a timed-out email while another request completes the shared refresh", async () => {
    const form = await openForm();
    fillDraft(form);
    const refresh = Promise.withResolvers();
    fetch.mockResolvedValueOnce(Response.json({}, { status: 401 }))
      .mockReturnValueOnce(refresh.promise)
      .mockResolvedValueOnce(Response.json({}, { status: 401 }))
      .mockImplementation(() => Promise.resolve(Response.json({ ok: true })));

    vi.useFakeTimers();
    fireEvent.click(form.submit);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1);
    });
    expect(fetch.mock.calls[1][0]).toMatch(/auth\/refresh$/);

    const otherRequest = apiRequest("/api/other");
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_010);
    });
    vi.useRealTimers();

    expect(await screen.findByRole("alert")).toHaveTextContent(en.admin.emailModal.uncertain);
    expect(form.submit).toBeEnabled();
    expect(form.subjectInput).toHaveValue(subject);
    expect(form.messageInput).toHaveValue(message);
    expect(fetch.mock.calls[0][1].signal.aborted).toBe(true);

    refresh.resolve(Response.json({ accessToken: "fresh" }));
    await expect(otherRequest).resolves.toMatchObject({ data: { ok: true } });
    expect(fetch.mock.calls.map(([url]) => url)).toEqual([
      expect.stringMatching(/\/send-email$/),
      expect.stringMatching(/\/auth\/refresh$/),
      "/api/other",
      "/api/other",
    ]);
    expect(fetch.mock.calls[3][1].headers.get("Authorization")).toBe("Bearer fresh");
    expect(toast.success).not.toHaveBeenCalled();
  });

  it("unlocks the form after timeout without retrying", async () => {
    const form = await openForm();
    fillDraft(form);
    fetch.mockReturnValueOnce(new Promise(() => {}));
    vi.useFakeTimers();
    fireEvent.click(form.submit);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_010);
    });
    vi.useRealTimers();
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(fetch.mock.calls[0][1].signal.aborted).toBe(true);
    expect(await screen.findByRole("alert")).toHaveTextContent(en.admin.emailModal.uncertain);
    expect(form.submit).toBeEnabled();
    expect(form.messageInput).toHaveValue(message);
  });
});
