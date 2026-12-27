import { getAppointmentCalendar } from "../api/appointmentCalendarService";

export const appointmentCalendarKey = ["adminAppointmentCalendar"];

export function appointmentCalendarOptions(user, range, accessDenied) {
  return {
    queryKey: accessDenied ? ["appointmentCalendarAccessDenied"] : [...appointmentCalendarKey, user?.id, user?.role, range.from, range.to],
    queryFn: ({ signal }) => getAppointmentCalendar(range, signal),
    enabled: user?.role === "ADMIN" && !accessDenied,
    staleTime: 30_000,
    gcTime: 300_000,
    refetchInterval: (query) => query.state.error?.status === 401 || query.state.error?.status === 403 ? false : 60_000,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: true,
    refetchOnReconnect: true,
    retry: (count, error) => count < 1 && (!error.status || error.status >= 500),
  };
}

export function invalidateAppointmentCalendar(client) {
  const filters = { queryKey: appointmentCalendarKey };
  if (client.getQueryCache().findAll(filters).length > 0) return client.invalidateQueries(filters);
  return Promise.resolve();
}

export function clearAppointmentCalendar(client) {
  void client.cancelQueries({ queryKey: appointmentCalendarKey });
  client.removeQueries({ queryKey: appointmentCalendarKey });
}
