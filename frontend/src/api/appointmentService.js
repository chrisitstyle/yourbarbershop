import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

export async function getAppointmentAvailability(offerId, date, signal) {
  const { data } = await apiRequest(`${API_BASE_URL}/appointments/availability?${new URLSearchParams({ offerId, date })}`, { signal });
  return data;
}

export async function getMonthlyAppointmentAvailability(offerId, month, signal, includeNext = false) {
  const params = new URLSearchParams({ offerId, month });
  if (includeNext) params.set("includeNext", "true");
  const { data } = await apiRequest(`${API_BASE_URL}/appointments/availability/monthly?${params}`, { signal });
  return data;
}
