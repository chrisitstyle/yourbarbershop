import {
  COST_SCALE,
  MAX_BUFFER_MINUTES,
  MAX_COST,
  MAX_DURATION_MINUTES,
  MAX_KIND_LENGTH,
  MIN_BUFFER_MINUTES,
  MIN_COST,
  MIN_DURATION_MINUTES,
  TIME_STEP_MINUTES,
} from "./offerConstraints";
import { exceedsCodePointLimit } from "./textValidation";

/** Compare equal-width decimal strings only after excluding fractional grosze. */
function validateCost(cost) {
  if (!/^[0-9]+(?:[.,][0-9]+)?$/.test(cost)) {
    return { key: "validation.offerCostFormat" };
  }

  const [integerPart, fractionalPart = ""] = cost.split(/[.,]/);
  if (/[1-9]/.test(fractionalPart.slice(COST_SCALE))) {
    return { key: "validation.offerCostPrecision" };
  }

  const normalizedIntegerPart = integerPart.replace(/^0+(?=\d)/, "");
  const normalizedCost =
    normalizedIntegerPart.padStart(MAX_COST.indexOf("."), "0") + "." +
    fractionalPart.slice(0, COST_SCALE).padEnd(COST_SCALE, "0");

  if (
    normalizedCost.length > MAX_COST.length ||
    normalizedCost > MAX_COST ||
    normalizedCost < MIN_COST.padStart(MAX_COST.length, "0")
  ) {
    return { key: "validation.offerCostRange", min: MIN_COST, max: MAX_COST };
  }
  return null;
}

/**
 * Validate raw text without modifying the displayed value.
 * @throws {RangeError} If the form supplies an unsupported field name.
 */
export function validateOfferField(name, value) {
  const isDurationField = name === "durationMinutes";
  if (name !== "kind" && name !== "cost" && !isDurationField && name !== "bufferMinutes") {
    throw new RangeError("Unsupported offer field: " + name);
  }

  if (!value?.trim()) {
    return { key: "validation.offerRequired" };
  }

  if (name === "kind") {
    return exceedsCodePointLimit(value, MAX_KIND_LENGTH)
      ? { key: "validation.offerKindLength", max: MAX_KIND_LENGTH }
      : null;
  }

  if (name === "cost") {
    return validateCost(value);
  }

  const minimumMinutes = isDurationField ? MIN_DURATION_MINUTES : MIN_BUFFER_MINUTES;
  const maximumMinutes = isDurationField ? MAX_DURATION_MINUTES : MAX_BUFFER_MINUTES;
  const minutes = Number(value);

  if (
    !/^\d+(?:\.0+)?$/.test(value) ||
    minutes < minimumMinutes ||
    minutes > maximumMinutes ||
    minutes % TIME_STEP_MINUTES !== 0
  ) {
    return {
      key: "validation.offerTime",
      min: minimumMinutes,
      max: maximumMinutes,
      step: TIME_STEP_MINUTES,
    };
  }
  return null;
}

/** Serialize validated fields, retaining the exact decimal price and any trailing zeros. */
export function toOfferRequest({ kind, cost, durationMinutes, bufferMinutes }) {
  return {
    kind,
    cost: cost.replace(",", "."),
    durationMinutes: Number(durationMinutes),
    bufferMinutes: Number(bufferMinutes),
  };
}
