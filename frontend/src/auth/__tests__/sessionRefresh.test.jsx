import { act, renderHook, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { AuthProvider } from "../AuthContext";
import { useAuth } from "../AuthContextValue";
import { logoutUser } from "../../api/authService";
import { API_BASE_URL } from "../../api/config";
import {
  apiRequest,
  clearAccessToken,
  getAuthorizationHeaders,
  setAccessToken,
} from "../../api/httpClient";

const refreshUrl = `${API_BASE_URL}/auth/refresh`;
const unauthorized = () => new Response(null, { status: 401 });

afterEach(() => {
  clearAccessToken();
  vi.unstubAllGlobals();
});

it("shares one cookie-only refresh and retries both requests with the new JWT", async () => {
  setAccessToken("expired");
  const fetchMock = vi.fn((url, options) => {
    if (url === refreshUrl) {
      expect(options.method).toBe("POST");
      expect(options.credentials).toBe("include");
      expect(options.headers.has("Authorization")).toBe(false);
      return Response.json({ accessToken: "renewed" });
    }

    return options.headers.get("Authorization") === "Bearer renewed"
      ? Response.json({ url })
      : unauthorized();
  });
  vi.stubGlobal("fetch", fetchMock);

  const urls = ["/orders", "/users/me"];
  const responses = await Promise.all(urls.map((url) => apiRequest(url)));

  expect(responses.map(({ data }) => data.url)).toEqual(urls);
  expect(fetchMock.mock.calls.filter(([url]) => url === refreshUrl)).toHaveLength(1);
  for (const url of urls) {
    const tokens = fetchMock.mock.calls
      .filter(([requestUrl]) => url === requestUrl)
      .map(([, options]) => options.headers.get("Authorization"));
    expect(tokens).toEqual(["Bearer expired", "Bearer renewed"]);
  }
});

it.each([
  ["rejected cookie", () => unauthorized(), false],
  ["server error", () => new Response(null, { status: 500 }), true],
  ["network failure", () => Promise.reject(new TypeError("offline")), true],
])("updates session state after a %s", async (_, refreshResponse, staysLoggedIn) => {
  const fetchMock = vi.fn()
    .mockResolvedValueOnce(Response.json({ accessToken: "initial", id: 1, role: "USER" }))
    .mockResolvedValueOnce(unauthorized())
    .mockImplementationOnce(refreshResponse);
  vi.stubGlobal("fetch", fetchMock);
  const { result } = renderHook(useAuth, { wrapper: AuthProvider });
  await waitFor(() => expect(result.current.isLoggedIn).toBe(true));

  await act(async () => {
    await expect(apiRequest("/users/me")).rejects.toThrow();
  });

  expect(fetchMock).toHaveBeenCalledTimes(3);
  expect(result.current.isLoggedIn).toBe(staysLoggedIn);
  expect(result.current.user).toEqual(staysLoggedIn ? { id: 1, role: "USER" } : null);
  expect(getAuthorizationHeaders()).toEqual(staysLoggedIn ? { Authorization: "Bearer initial" } : {});
});

it("logs out with the refresh cookie even when the access token has expired", async () => {
  setAccessToken("expired");
  const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }));
  vi.stubGlobal("fetch", fetchMock);

  await logoutUser();

  expect(fetchMock).toHaveBeenCalledTimes(1);
  const [[url, options]] = fetchMock.mock.calls;
  expect(url).toBe(`${API_BASE_URL}/auth/logout`);
  expect(options.method).toBe("POST");
  expect(options.credentials).toBe("include");
  expect(options.headers.has("Authorization")).toBe(false);
});
