/** Show the booked total for the current service, including its original buffer. */
export function adminOfferLabel(offer, t) {
  const title = `${offer.kind} - ${offer.cost} ${t("common.currency")}`;
  return offer.totalMinutes == null ? title : `${title} · ${offer.totalMinutes} min`;
}
