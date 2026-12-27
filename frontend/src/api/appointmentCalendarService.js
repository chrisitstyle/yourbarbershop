import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

const calendarUrl = `${API_BASE_URL}/admin/appointments/calendar`;

export async function getAppointmentCalendar({ from, to }, signal, filters) {
  const { data } = filters
    ? await apiRequest(calendarUrl + "/search", { method: "POST", data: { from, to, ...filters }, signal })
    : await apiRequest(calendarUrl + "?" + new URLSearchParams({ from, to }), { signal });
  return data;
}

export async function getAppointmentDetails(appointmentId, signal) {
  const [type, id] = appointmentId.split(":");
  const { data } = await apiRequest(`${calendarUrl}/${encodeURIComponent(type)}/${encodeURIComponent(id)}`, { signal });
  return data;
}
