import { expect, it } from "vitest";
import { toOfferRequest, validateOfferField } from "../offerValidation";

it.each(["", "   ", "\t", null, undefined])("requires every field for %s", (value) => {
  for (const field of ["kind", "cost", "durationMinutes", "bufferMinutes"]) {
    expect(validateOfferField(field, value)?.key).toBe("validation.offerRequired");
  }
});

it.each([44, 45, 46])("counts %i Unicode code points without normalization", (length) => {
  const name = "Ł".repeat(length - 3) + "e\u0301😀";
  expect(validateOfferField("kind", name) === null).toBe(length <= 45);
});

it.each(["0.01", "0,01", "12", "00012,34000", "12.340", "999.9900", "999,99", "1." + "0".repeat(80)])(
  "preserves the exact decimal value of %s",
  (cost) => {
    expect(validateOfferField("cost", cost)).toBeNull();
    expect(toOfferRequest({ kind: " Trim ", cost, durationMinutes: "30", bufferMinutes: "0" }))
      .toEqual({ kind: " Trim ", cost: cost.replace(",", "."), durationMinutes: 30, bufferMinutes: 0 });
  },
);

it.each(["0", "0.00", "0000,000", "1000", "1000.00", "999999999999999999999"])(
  "rejects out-of-range price %s",
  (cost) => {
    expect(validateOfferField("cost", cost)?.key).toBe("validation.offerCostRange");
  },
);

it.each(["12.345", "12,345", "0.001", "999.990000000000000001"])("refuses rounding %s", (cost) => {
  expect(validateOfferField("cost", cost)?.key).toBe("validation.offerCostPrecision");
});

it.each(["12,", "12.", ".5", "1e2", "1E-2", "1e2147483647", "12,3.4", "1,,2", "-1", "1 000", "Infinity"])(
  "rejects incomplete or unsupported notation %s",
  (cost) => {
    expect(validateOfferField("cost", cost)?.key).toBe("validation.offerCostFormat");
  },
);

it.each([
  ["durationMinutes", ["5", "30", "180"], ["0", "7", "30.5", "185"]],
  ["bufferMinutes", ["0", "5", "30"], ["-5", "1", "35"]],
])("validates the bounds and step of %s", (name, valid, invalid) => {
  for (const value of valid) {
    expect(validateOfferField(name, value)).toBeNull();
  }
  for (const value of invalid) {
    expect(validateOfferField(name, value)?.key).toBe("validation.offerTime");
  }
});

it.each(["", "0", "5", "35"])("rejects an unknown field regardless of its value (%s)", (value) => {
  expect(() => validateOfferField("unknown", value)).toThrow(RangeError);
});
