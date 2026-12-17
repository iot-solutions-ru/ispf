/** @vitest-environment jsdom */
import { describe, expect, it } from "vitest";
import type { AuthSession } from "./session";
import {
  resolveInitialAppMode,
  resolveOperatorAppId,
  safeAppsReturnUrl,
  shouldOpenOperatorShell,
} from "./routing";

const adminSession: AuthSession = {
  token: "t",
  username: "admin",
  displayName: "Admin",
  roles: ["admin"],
  autoStartEnabled: true,
  autoStartApp: "alarm-console",
};

const operatorSession: AuthSession = {
  token: "t",
  username: "op1",
  displayName: "Operator",
  roles: ["operator"],
  autoStartEnabled: true,
  autoStartApp: "demo",
};

function withSearch(search: string): void {
  window.history.replaceState({}, "", search || "/");
}

describe("resolveInitialAppMode", () => {
  it("defaults configurators to admin even when auto-start is configured", () => {
    withSearch("/");
    expect(resolveInitialAppMode(adminSession)).toBe("admin");
  });

  it("honours explicit operator deep link for configurators", () => {
    withSearch("/?mode=operator&app=demo");
    expect(resolveInitialAppMode(adminSession)).toBe("operator");
  });

  it("defaults pure operator role to operator shell", () => {
    withSearch("/");
    expect(resolveInitialAppMode(operatorSession)).toBe("operator");
  });
});

describe("shouldOpenOperatorShell", () => {
  it("keeps configurators in admin shell when appMode is admin", () => {
    withSearch("/?mode=admin");
    expect(shouldOpenOperatorShell(adminSession, "admin")).toBe(false);
  });

  it("opens operator shell for explicit operator mode", () => {
    withSearch("/?mode=operator&app=demo");
    expect(shouldOpenOperatorShell(adminSession, "operator")).toBe(true);
  });

  it("opens operator shell for operator-only users", () => {
    withSearch("/");
    expect(shouldOpenOperatorShell(operatorSession, "operator")).toBe(true);
  });
});

describe("safeAppsReturnUrl", () => {
  it("keeps a ui-pack path and drops anything else", () => {
    expect(safeAppsReturnUrl("/apps/nmtp-des/")).toBe("/apps/nmtp-des/");
    expect(safeAppsReturnUrl("/apps/nmtp-des/?tab=kpi")).toBe("/apps/nmtp-des/?tab=kpi");
    expect(safeAppsReturnUrl("/apps/nmtp-des/?q=100%")).toBe("/apps/nmtp-des/?q=100%");
    expect(safeAppsReturnUrl("/apps/nmtp-des/../admin")).toBeNull();
    expect(safeAppsReturnUrl("/apps/nmtp-des/\t/../admin")).toBeNull();
    expect(safeAppsReturnUrl("/apps/nmtp-des/\n/../admin")).toBeNull();
    expect(safeAppsReturnUrl("/apps/nmtp-des/\r/../admin")).toBeNull();
    expect(safeAppsReturnUrl("/apps/%09/../admin")).toBeNull();
    expect(safeAppsReturnUrl("/apps/%2e%2e/admin")).toBeNull();
    expect(safeAppsReturnUrl("//evil.example/apps/nmtp-des/")).toBeNull();
    expect(safeAppsReturnUrl("https://evil.example/apps/nmtp-des/")).toBeNull();
    expect(safeAppsReturnUrl("/admin")).toBeNull();
  });
});

describe("resolveOperatorAppId", () => {
  it("prefers URL app over session auto-start", () => {
    withSearch("/?app=demo");
    expect(resolveOperatorAppId(adminSession)).toBe("demo");
  });
});
