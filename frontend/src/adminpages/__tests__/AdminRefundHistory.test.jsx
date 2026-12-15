import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createInstance } from "i18next";
import { I18nextProvider } from "react-i18next";
import { describe, expect, it, vi } from "vitest";
import { fetchAuditLogs } from "../../api/auditService";
import { getAdminRefundHistory, getAdminRefundDetails } from "../../api/adminRefundService";
import en from "../../api/locales/en.json";
import pl from "../../api/locales/pl.json";
import { QueryWrapper } from "../../hooks/__tests__/wrapper";
import AdminRefundHistory from "../AdminRefundHistory";
import AuditLogsTable from "../AuditLogsTable";

vi.mock("../../api/adminRefundService");
vi.mock("../../api/auditService");

const auditTones = {
  LATE_REFUND_REQUESTED: "primary",
  LATE_REFUND_RECHECKED: "info",
  LATE_REFUND_STATUS_CHANGED: "info",
  LATE_REFUND_REVIEW_REQUIRED: "warning",
};

describe.each([["pl", pl], ["en", en]])("refund administration (%s)", (lng, translation) => {
  async function renderPage(page) {
    const i18n = createInstance();
    await i18n.init({ lng, resources: { [lng]: { translation } } });
    render(
      <I18nextProvider i18n={i18n}>
        <QueryWrapper>{page}</QueryWrapper>
      </I18nextProvider>,
    );
  }

  it.each([
    ["historical refund", {}, "reservationCancellation"],
    ["standard refund", { lateCaptureIncidentId: null }, "reservationCancellation"],
    ["late payment refund", { lateCaptureIncidentId: 781 }, "latePayment"],
  ])("shows the reason in history and details for a %s", async (_, incident, reason) => {
    const refund = { refundId: 42, amount: 40, currency: "PLN", status: "PENDING" };
    const history = translation.admin.refundHistory;
    getAdminRefundHistory.mockResolvedValue({
      content: [{ ...refund, ...incident, reservationId: 101, reservationType: "GUEST" }],
      totalElements: 1,
      totalPages: 1,
    });
    getAdminRefundDetails.mockResolvedValue({ ...refund, ...incident, paymentId: 99, requestedAt: "2026-07-12T18:45:00Z" });

    await renderPage(<AdminRefundHistory />);
    const row = await screen.findByRole("row", { name: /#101/ });
    expect(within(row).getByRole("cell", { name: history.reasons[reason] })).toBeVisible();
    await userEvent.click(within(row).getByRole("button", { name: history.viewDetails }));

    const modal = within(await screen.findByRole("dialog"));
    expect(await modal.findByText(history.reasons[reason])).toBeVisible();
    expect(modal.getByText(/20:45/)).toBeVisible();
    expect(modal.getByText(history.reason)).toBeVisible();
    expect(getAdminRefundDetails).toHaveBeenCalledWith(42);
    const incidentLabel = translation.admin.refundDetails.incidentId;
    if (incident.lateCaptureIncidentId != null) {
      expect(modal.getByText(incidentLabel)).toBeVisible();
      expect(modal.getByText("#781")).toBeVisible();
    } else {
      expect(modal.queryByText(incidentLabel)).not.toBeInTheDocument();
    }
  });

  it("renders translated audit actions with their contextual colors", async () => {
    fetchAuditLogs.mockResolvedValue(Object.keys(auditTones).map((action, index) => ({
      id: index + 1,
      timestamp: index % 2 ? "2026-10-25T02:30:00+02:00" : "2026-10-25T01:30:00Z",
      action,
      entityType: "GUEST_ORDER",
      entityId: 101,
    })));
    await renderPage(<AuditLogsTable />);

    for (const [action, tone] of Object.entries(auditTones)) {
      const badge = await screen.findByText(translation.enums[action]);
      expect(badge).toBeVisible();
      expect(badge).toHaveClass("text-bg-" + tone);
    }
    expect(screen.getAllByText(/02:30:00 .*Europe\/Warsaw, UTC\+02:00/)).toHaveLength(2);
    expect(screen.getAllByText(/02:30:00 .*Europe\/Warsaw, UTC\+01:00/)).toHaveLength(2);
  });
});
