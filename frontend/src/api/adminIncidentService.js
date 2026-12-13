import { API_BASE_URL } from "./config";
import { apiRequest } from "./httpClient";

const checkout = API_BASE_URL + "/admin/checkout-incidents";
const late = API_BASE_URL + "/admin/payment-incidents/late-payments";

export async function listIncidents(kind, page, size, filters, signal) {
  const params = new URLSearchParams({ page, size });
  for (const [key, value] of Object.entries(filters)) {
    if (value) params.set(key, value);
  }
  const url = kind === "checkout" ? checkout : late;
  const response = await apiRequest(url + "?" + params, { signal });
  if (kind === "checkout") {
    const count = response.headers["x-total-count"];
    if (!/^\d+$/.test(count) || !Number.isSafeInteger(Number(count))) {
      throw new Error("Missing or invalid Checkout incident count");
    }
    return { items: response.data, totalElements: Number(count) };
  }
  return response.data;
}

export async function getIncident(kind, id, signal) {
  const url = kind === "checkout" ? checkout : late;
  return (await apiRequest(url + "/" + id, { signal })).data;
}

export async function verifySession(id, sessionId) {
  return (await apiRequest(checkout + "/" + id + "/verify-session", {
    method: "POST", data: { sessionId },
  })).data;
}

export async function confirmAbsence(id, stripeSupportCase) {
  await apiRequest(checkout + "/" + id + "/confirm-absence", {
    method: "POST", data: { stripeSupportCase },
  });
}

export async function refundLatePayment(id) {
  return (await apiRequest(late + "/" + id + "/refund", { method: "POST" })).data;
}
