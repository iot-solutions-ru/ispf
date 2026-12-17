import type { AuthSession } from "./session";
import { isConfiguratorSession } from "./session";

export function shouldOpenOperatorShell(
  session: AuthSession | null,
  appMode: "admin" | "operator"
): boolean {
  if (!session) {
    return false;
  }
  const params = new URLSearchParams(window.location.search);
  if (params.get("mode") === "admin" && isConfiguratorSession(session)) {
    return false;
  }
  if (appMode === "admin" && isConfiguratorSession(session)) {
    return false;
  }
  if (params.get("mode") === "operator" || appMode === "operator") {
    return true;
  }
  if (!isConfiguratorSession(session)) {
    return true;
  }
  return session.autoStartEnabled === true && Boolean(session.autoStartApp);
}

export function resolveOperatorAppId(
  session: AuthSession | null,
  params: URLSearchParams = new URLSearchParams(window.location.search)
): string | null {
  const fromUrl = params.get("app");
  if (fromUrl) {
    return fromUrl;
  }
  if (session?.autoStartEnabled && session.autoStartApp) {
    return session.autoStartApp;
  }
  return null;
}

export function resolveInitialAppMode(session: AuthSession | null): "admin" | "operator" {
  const params = new URLSearchParams(window.location.search);
  const urlMode = params.get("mode");
  if (urlMode === "operator") {
    return "operator";
  }
  if (urlMode === "admin") {
    return "admin";
  }
  // Operator-only accounts always land in operator shell.
  if (!isConfiguratorSession(session)) {
    return "operator";
  }
  // Configurators (admin/developer/tenant-admin) default to admin console.
  // autoStartApp is for dedicated operator accounts — not for admin login.
  return "admin";
}

const APPS_RETURN_KEY = "ispf-apps-return";

function hasAsciiControl(path: string): boolean {
  for (let i = 0; i < path.length; i += 1) {
    const code = path.charCodeAt(i);
    if (code <= 0x1f || code === 0x7f) {
      return true;
    }
  }
  return false;
}

/**
 * Same-origin ui-pack path. The caller passes a value already decoded once
 * ({@code URLSearchParams.get}). Dot segments are rejected so {@code /apps/a/../admin}
 * cannot leave the pack. A literal {@code %} in a query is kept.
 * Tab, newline, and carriage return are rejected, including {@code %09}/{@code %0A}/{@code %0D},
 * because the browser strips them before resolving {@code ..}.
 */
export function safeAppsReturnUrl(value: string | null): string | null {
  if (!value) {
    return null;
  }
  const path = value.trim();
  if (!path.startsWith("/apps/") || path.startsWith("//") || path.includes("\\") || path.includes("://")) {
    return null;
  }
  if (hasAsciiControl(path) || /%(?:[01][0-9a-f]|7f)/i.test(path) || /%2e/i.test(path)) {
    return null;
  }
  const pathOnly = path.split(/[?#]/, 1)[0];
  const segments = pathOnly.split("/");
  if (segments.some((segment) => segment === "." || segment === "..")) {
    return null;
  }
  return path;
}

/** Remember a safe return across an OIDC round-trip, which drops the page query. */
export function stashAppsReturnFromLocation(): void {
  const value = safeAppsReturnUrl(new URLSearchParams(window.location.search).get("returnUrl"));
  if (value) {
    sessionStorage.setItem(APPS_RETURN_KEY, value);
  } else {
    sessionStorage.removeItem(APPS_RETURN_KEY);
  }
}

export function takeStashedAppsReturn(): string | null {
  const raw = sessionStorage.getItem(APPS_RETURN_KEY);
  sessionStorage.removeItem(APPS_RETURN_KEY);
  return safeAppsReturnUrl(raw);
}
