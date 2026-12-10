import { describe, it, expect, vi } from "vitest";
import { canAdminCancelReservation, canLookUpRefund } from "../../adminpages/utils/adminOrderCancellationRules";
import { getOrderModificationRules } from "../../adminpages/utils/orderModificationRules";
import { getPaymentMethods, isOnlinePayment } from "../paymentMethods";

describe("paymentMethods utility", () => {
  it("should return an array of payment methods mapped with translation function", () => {
    // given
    // mock the translation function (t) to return a predictable string
    const mockTranslationFn = vi.fn((key) => `translated_${key}`);

    // when
    const result = getPaymentMethods(mockTranslationFn);

    // then
    expect(result).toHaveLength(4);

    // verify the structure and correct mapping
    expect(result[0]).toEqual({
      value: "GOTOWKA",
      label: "translated_orders.paymentCash",
    });

    expect(result[1]).toEqual({
      value: "KARTA_NA_MIEJSCU",
      label: "translated_orders.paymentCardOnSite",
    });

    expect(result[2]).toEqual({
      value: "KARTA_ONLINE",
      label: "translated_orders.paymentCardOnline",
    });
    expect(result[3]).toEqual({
      value: "BLIK_ONLINE",
      label: "translated_enums.BLIK_ONLINE",
    });
    expect(mockTranslationFn).toHaveBeenCalledTimes(4);
  });
});

describe("online reservation rules", () => {
  it.each(["KARTA_ONLINE", "BLIK_ONLINE"])("applies payment and refund rules to %s", (paymentMethod) => {
    const pending = { orderStatus: "NOWE", paymentMethod, paymentStatus: "OCZEKUJE_NA_PLATNOSC" };
    const paid = { ...pending, paymentStatus: "OPLACONA" };
    expect(isOnlinePayment(paymentMethod)).toBe(true);
    expect(getOrderModificationRules(pending)).toMatchObject({ isOfferChangeBlocked: true, canComplete: false });
    expect(canAdminCancelReservation(pending)).toBe(false);
    expect(getOrderModificationRules(paid).canComplete).toBe(true);
    expect(canAdminCancelReservation(paid)).toBe(true);
    const cancelled = { ...paid, orderStatus: "ANULOWANE" };
    expect(canAdminCancelReservation(cancelled)).toBe(false);
    expect(canLookUpRefund(cancelled)).toBe(true);
    expect(canLookUpRefund(paid)).toBe(false);
  });

  it.each(["GOTOWKA", "KARTA_NA_MIEJSCU"])("keeps %s payable on site", (method) => {
    expect(isOnlinePayment(method)).toBe(false);
    expect(canLookUpRefund({ orderStatus: "ANULOWANE", paymentMethod: method })).toBe(false);
  });
});
