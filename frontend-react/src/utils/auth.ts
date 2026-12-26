const AUTH_TOKEN_KEY = "aster_auth_token";
export const AUTH_REQUIRED_EVENT = "aster:auth-required";
export const AUTH_UPDATED_EVENT = "aster:auth-updated";

export function getAuthToken(): string {
  try {
    return window.localStorage.getItem(AUTH_TOKEN_KEY) || "";
  } catch {
    return "";
  }
}

export function setAuthToken(token: string) {
  try {
    const trimmed = token.trim();
    if (trimmed) window.localStorage.setItem(AUTH_TOKEN_KEY, trimmed);
    else window.localStorage.removeItem(AUTH_TOKEN_KEY);
    window.dispatchEvent(new Event(AUTH_UPDATED_EVENT));
  } catch {
    // Ignore storage failures (e.g. private mode restrictions).
  }
}

export function clearAuthToken() {
  setAuthToken("");
}

export function authHeaders(): Record<string, string> {
  const token = getAuthToken();
  return token ? { Authorization: `Bearer ${token}` } : {};
}

export function notifyAuthRequired() {
  window.dispatchEvent(new Event(AUTH_REQUIRED_EVENT));
}
