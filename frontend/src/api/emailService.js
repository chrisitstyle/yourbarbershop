import { API_BASE_URL } from "./config.js";
import { apiRequest } from "./httpClient.js";

const EMAIL_SUBMISSION_TIMEOUT_MS = 30_000;

/** Bound the entire submission, including any wait for a shared authentication refresh. */
export async function sendAdminEmail({ to, subject, message }) {
  const abortController = new AbortController();
  let timeoutId;

  const timeout = new Promise((_, reject) => {
    timeoutId = setTimeout(() => {
      abortController.abort();
      reject(new DOMException("Email submission timed out", "TimeoutError"));
    }, EMAIL_SUBMISSION_TIMEOUT_MS);
  });

  try {
    const emailRequest = apiRequest(`${API_BASE_URL}/send-email`, {
      method: "POST",
      data: { to, subject, message },
      signal: abortController.signal,
    });

    return await Promise.race([emailRequest, timeout]);
  } finally {
    clearTimeout(timeoutId);
  }
}
