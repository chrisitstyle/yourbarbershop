import { getAppointmentAvailability } from "../api/appointmentService";

export function dailyAvailabilityOptions(offerId, date) {
  return {
    queryKey: ["appointmentAvailability", Number(offerId), date],
    queryFn: ({ signal }) => getAppointmentAvailability(Number(offerId), date, signal),
    staleTime: 0,
    retry: false,
  };
}

export function invalidateBookingAvailability(client, date, { includeDay = true } = {}) {
  return client.invalidateQueries({
    predicate: ({ queryKey: [type, , period, variant, today] }) => {
      if (type === "appointmentAvailability") return includeDay && (!date || period === date);
      if (type !== "appointmentMonthlyAvailability") return false;
      if (!date || period === date.slice(0, 7)) return true;
      if (variant !== "withNext" || date < today) return false;
      const through = new Date(today + "T00:00:00Z");
      through.setUTCDate(through.getUTCDate() + 89);
      return date <= through.toISOString().slice(0, 10);
    },
  });
}
