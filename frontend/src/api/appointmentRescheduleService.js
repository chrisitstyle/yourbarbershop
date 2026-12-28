import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

const url = id => API_BASE_URL + "/admin/appointments/" + id.replace(":", "/") + "/reschedule";

export async function moveAvailability(id, params, signal) {
  const { data } = await apiRequest(url(id) + "/availability?" + new URLSearchParams(params), { signal });
  return data;
}

export async function reschedule(id, payload, key) {
  const { data } = await apiRequest(url(id), {
    method: "POST", data: payload, headers: { "Idempotency-Key": key },
  });
  return data;
}
