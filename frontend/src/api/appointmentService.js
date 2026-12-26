import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

export async function getAppointmentAvailability(offerId, date, signal) {
  const { data } = await apiRequest(`${API_BASE_URL}/appointments/availability?${new URLSearchParams({ offerId, date })}`, { signal });
  return data;
}

export async function getMonthlyAppointmentAvailability(offerId, month, signal) {
  const { data } = await apiRequest(`${API_BASE_URL}/appointments/availability/monthly?${new URLSearchParams({ offerId, month })}`, { signal });
  return data;
}
