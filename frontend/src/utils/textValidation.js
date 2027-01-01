/** Count Unicode code points without normalization. Missing values have zero length. */
export function getCodePointLength(value) {
  return Array.from(value ?? "").length;
}

/** Check the inclusive storage limit of the value prepared for submission. */
export function exceedsCodePointLimit(value, maxLength) {
  return getCodePointLength(value) > maxLength;
}
