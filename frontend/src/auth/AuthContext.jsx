import { useCallback, useEffect, useState, useMemo } from "react";
import {
  clearAccessToken,
  onSessionExpired,
  setAccessToken,
} from "../api/httpClient.js";
import {
  loginUser,
  logoutUser,
  refreshSession,
  registerUser,
  verifyEmailLoginCode,
} from "../api/authService.js";
import { AuthContext } from "./AuthContextValue.js";

const buildUserFromAuthResponse = (authResponse) => ({
  id: authResponse.id,
  role: authResponse.role,
});

export const AuthProvider = ({ children }) => {
  const [isLoggedIn, setIsLoggedIn] = useState(false);
  const [user, setUser] = useState(null);
  const [authLoading, setAuthLoading] = useState(true);

  const applyAuthResponse = useCallback((authResponse) => {
    setAccessToken(authResponse.accessToken);
    setUser(buildUserFromAuthResponse(authResponse));
    setIsLoggedIn(true);
  }, []);

  const clearAuthState = useCallback(() => {
    clearAccessToken();
    setUser(null);
    setIsLoggedIn(false);
    localStorage.removeItem("token");
    localStorage.removeItem("user");
  }, []);

  useEffect(() => {
    let isActive = true;
    const unsubscribe = onSessionExpired(clearAuthState);

    const bootstrapAuth = async () => {
      try {
        localStorage.removeItem("token");
        localStorage.removeItem("user");

        const authResponse = await refreshSession();

        if (isActive) {
          applyAuthResponse(authResponse);
        }
      } catch (error) {
        if (error?.status !== 401) {
          console.error("Failed to restore authentication session:", error);
        }
      } finally {
        if (isActive) {
          setAuthLoading(false);
        }
      }
    };

    bootstrapAuth();

    return () => {
      isActive = false;
      unsubscribe();
    };
  }, [applyAuthResponse, clearAuthState]);

  // wrap methods in useCallback to keep their references stable
  const login = useCallback(
    async (email, password) => {
      const authResponse = await loginUser(email, password);
      applyAuthResponse(authResponse);
      return authResponse;
    },
    [applyAuthResponse],
  );

  const register = useCallback(
    async (userData) => {
      const authResponse = await registerUser(userData);
      applyAuthResponse(authResponse);
      return authResponse;
    },
    [applyAuthResponse],
  );

  const loginWithEmailCode = useCallback(
    async (email, code) => {
      const authResponse = await verifyEmailLoginCode(email, code);
      applyAuthResponse(authResponse);
      return authResponse;
    },
    [applyAuthResponse],
  );

  const refreshAuth = useCallback(async () => {
    const authResponse = await refreshSession();
    applyAuthResponse(authResponse);
    return authResponse;
  }, [applyAuthResponse]);

  const logout = useCallback(async () => {
    try {
      await logoutUser();
    } finally {
      clearAuthState();
    }
  }, [clearAuthState]);

  // use useMemo to prevent recreating the context object on every render
  const contextValue = useMemo(
    () => ({
      isLoggedIn,
      user,
      authLoading,
      login,
      register,
      loginWithEmailCode,
      refreshAuth,
      logout,
    }),
    [
      isLoggedIn,
      user,
      authLoading,
      login,
      register,
      loginWithEmailCode,
      refreshAuth,
      logout,
    ],
  );

  return (
    <AuthContext.Provider value={contextValue}>{children}</AuthContext.Provider>
  );
};
