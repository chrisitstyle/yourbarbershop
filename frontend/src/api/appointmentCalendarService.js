import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

export async function getAppointmentCalendar({ from, to }, signal) {
  const params = new URLSearchParams({ from, to });
  const { data } = await apiRequest(`${API_BASE_URL}/admin/appointments/calendar?${params}`, { signal });
  return data;
}
