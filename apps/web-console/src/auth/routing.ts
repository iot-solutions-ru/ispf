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

/** Same-origin ui-pack path. Rejects protocol-relative and backslash tricks. */
export function safeAppsReturnUrl(value: string | null): string | null {
  if (!value) {
    return null;
  }
  let path = value.trim();
  try {
    path = decodeURIComponent(path);
  } catch {
    return null;
  }
  if (!path.startsWith("/apps/") || path.startsWith("//") || path.includes("\\") || path.includes("://")) {
    return null;
  }
  return path;
}
