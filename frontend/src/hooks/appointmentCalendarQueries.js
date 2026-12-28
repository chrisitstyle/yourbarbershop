import { getAppointmentCalendar, getAppointmentDetails } from "../api/appointmentCalendarService";

export const appointmentCalendarKey = ["adminAppointmentCalendar"];

const denied = (error) => error?.status === 401 || error?.status === 403;
const refreshOptions = {
  staleTime: 30_000,
  refetchInterval: (query) => denied(query.state.error) || query.state.error?.status === 404 ? false : 60_000,
  refetchIntervalInBackground: false,
  refetchOnWindowFocus: true,
  refetchOnReconnect: true,
  retry: (count, error) => count < 1 && (!error.status || error.status >= 500),
};

// The mounted live calendar coordinates focus, reconnect and fallback for all its observers.
export const liveRefresh = {
  refetchOnWindowFocus: false, refetchOnReconnect: false, refetchInterval: false,
};

export function appointmentCalendarOptions(user, range, accessDenied, selection) {
  const revision = selection?.revision;
  return {
    ...refreshOptions,
    queryKey: accessDenied
      ? ["appointmentCalendarAccessDenied"]
      : [...appointmentCalendarKey, user?.id, user?.role, range.from, range.to, ...(revision ? [revision] : [])],
    queryFn: ({ signal }) => selection
      ? getAppointmentCalendar(range, signal, selection.criteria)
      : getAppointmentCalendar(range, signal),
    enabled: user?.role === "ADMIN" && !accessDenied,
    gcTime: 300_000,
  };
}

export function appointmentDetailsOptions(user, id, accessDenied) {
  return {
    ...refreshOptions,
    queryKey: id && !accessDenied
      ? [...appointmentCalendarKey, "details", user?.id, user?.role, id]
      : ["appointmentCalendarDetailsClosed"],
    queryFn: ({ signal }) => getAppointmentDetails(id, signal),
    enabled: Boolean(id) && user?.role === "ADMIN" && !accessDenied,
    gcTime: 0,
    staleTime: 0,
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
