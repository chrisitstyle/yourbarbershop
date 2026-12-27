import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

const base = API_BASE_URL + "/admin/appointments";

export async function searchAppointmentCustomers(query, signal) {
  const { data } = await apiRequest(base + "/customers/search", { method: "POST", data: { query }, signal });
  return data;
}

export async function getAdminAppointmentAvailability(date, offerId, signal, includeNext = false) {
  const params = new URLSearchParams({ date });
  if (offerId) params.set("offerId", offerId);
  if (includeNext) params.set("includeNext", "true");
  const { data } = await apiRequest(base + "/availability?" + params, { signal });
  return data;
}

export async function createAdminAppointment(request, key) {
  const { data } = await apiRequest(base, { method: "POST", data: request, headers: { "Idempotency-Key": key } });
  return data;
}

export const appointmentAccessDenied = (error) => error?.status === 401 || error?.status === 403;
