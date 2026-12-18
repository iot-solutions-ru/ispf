import type { Page, Route } from "@playwright/test";
import { expect } from "@playwright/test";

export interface MockAuthSession {
  token: string;
  username: string;
  displayName: string;
  roles: string[];
}

export const MOCK_ADMIN_SESSION: MockAuthSession = {
  token: "e2e-mock-token",
  username: "admin",
  displayName: "Admin",
  roles: ["admin"],
};

export const MOCK_DEVICE_PATH = "root.platform.devices.lab-sensor";
export const MOCK_DASHBOARD_PATH = "root.platform.dashboards.ops-board";
export const MOCK_DEMO_SENSOR_DASHBOARD_PATH = "root.platform.dashboards.demo-sensor";

const NOW = "2026-06-28T00:00:00.000Z";

function json(route: Route, body: unknown, status = 200, headers?: Record<string, string>) {
  return route.fulfill({
    status,
    contentType: "application/json",
    headers,
    body: JSON.stringify(body),
  });
}

function mockObject(
  path: string,
  type: string,
  displayName: string,
  extra: { variableNames?: string[]; revision?: number } = {},
) {
  return {
    id: path.replace(/\./g, "-"),
    path,
    type,
    displayName,
    description: "",
    templateId: null,
    createdAt: NOW,
    sortOrder: 0,
    variableNames: extra.variableNames ?? [],
    eventNames: [],
    revision: extra.revision ?? 0,
  };
}

const TREE_CHILDREN: Record<string, ReturnType<typeof mockObject>[]> = {
  root: [mockObject("root.platform", "PLATFORM", "Platform")],
  "root.platform": [
    mockObject("root.platform.devices", "DEVICES", "Devices"),
    mockObject("root.platform.dashboards", "DASHBOARDS", "Dashboards"),
    mockObject("root.platform.sim-models", "SIM_MODELS", "Sim models"),
    mockObject("root.platform.reports", "REPORTS", "Reports"),
    mockObject("root.platform.workflows", "WORKFLOWS", "Workflows"),
  ],
  "root.platform.sim-models": [mockObject("root.platform.sim-models.line", "SIM_MODEL", "Assembly line")],
  "root.platform.reports": [mockObject("root.platform.reports.shift", "REPORT", "Shift report")],
  "root.platform.workflows": [
    mockObject("root.platform.workflows.review", "WORKFLOW", "Order review"),
  ],
  "root.platform.devices": [
    mockObject(MOCK_DEVICE_PATH, "DEVICE", "Lab sensor", { variableNames: ["temperature"] }),
  ],
  "root.platform.dashboards": [
    mockObject(MOCK_DASHBOARD_PATH, "DASHBOARD", "Ops board"),
  ],
};

const ALL_MOCK_OBJECTS = Object.values(TREE_CHILDREN).flat();

function flattenMockTree(): ReturnType<typeof mockObject>[] {
  const items: ReturnType<typeof mockObject>[] = [];
  const visit = (parent: string) => {
    for (const child of TREE_CHILDREN[parent] ?? []) {
      items.push(child);
      visit(child.path);
    }
  };
  visit("root");
  return items;
}

const FLAT_MOCK_TREE = flattenMockTree();

export const MOCK_DEVICE_EDITOR = {
  object: mockObject(MOCK_DEVICE_PATH, "DEVICE", "Lab sensor", {
    variableNames: ["temperature"],
    revision: 1,
  }),
  variables: [
    {
      name: "temperature",
      value: {
        schema: {
          name: "temperature",
          fields: [{ name: "value", type: "DOUBLE" }],
        },
        rows: [{ value: 21.5 }],
      },
      readable: true,
      writable: true,
      updatedAt: NOW,
      historyEnabled: false,
      historyRetentionDays: null,
    },
  ],
  events: [],
  functions: [],
};

const MOCK_DASHBOARD_LAYOUT = {
  columns: 84,
  rowHeight: 8,
  widgets: [
    {
      id: "w1",
      type: "label",
      title: "E2E KPI",
      text: "42.5 °C",
      x: 0,
      y: 0,
      w: 28,
      h: 14,
    },
  ],
};

const MOCK_DEMO_SENSOR_LAYOUT = {
  columns: 84,
  rowHeight: 8,
  widgets: [
    {
      id: "w-demo-sensor",
      type: "label",
      title: "Temperature",
      text: "21.0 °C",
      x: 0,
      y: 0,
      w: 28,
      h: 14,
    },
  ],
};

const MOCK_DEMO_SENSOR_DASHBOARD_VIEW = {
  path: MOCK_DEMO_SENSOR_DASHBOARD_PATH,
  title: "Demo sensor",
  refreshIntervalMs: 5000,
  layoutJson: JSON.stringify(MOCK_DEMO_SENSOR_LAYOUT),
  layout: MOCK_DEMO_SENSOR_LAYOUT,
};

const MOCK_DASHBOARD_VIEW = {
  path: MOCK_DASHBOARD_PATH,
  title: "Ops board",
  refreshIntervalMs: 5000,
  layoutJson: JSON.stringify(MOCK_DASHBOARD_LAYOUT),
  layout: MOCK_DASHBOARD_LAYOUT,
};

export const MOCK_E2E_OPERATOR_UI = {
  appId: "e2e-operator",
  title: "E2E Operator",
  defaultDashboard: MOCK_DASHBOARD_PATH,
  dashboards: [{ path: MOCK_DASHBOARD_PATH, title: "Ops board" }],
  alarmBar: {
    enabled: true,
    position: "top",
    minLevel: "WARNING",
    rules: [
      {
        id: "e2e-high-temp",
        eventNames: ["high-temp"],
        title: "High temperature",
        minLevel: "WARNING",
      },
    ],
  },
} as const;

const MOCK_ANALYTICS_CATALOG = [
  {
    id: "movingAvg",
    displayName: "Moving average",
    tier: "A",
    kinds: ["reactive", "historian"],
    syntax: "movingAvg(sourceVar, windowSec)",
    parameters: [
      {
        name: "sourceVar",
        type: "string",
        required: true,
        description: "Source variable",
        defaultValue: "temperature",
      },
      {
        name: "windowSec",
        type: "number",
        required: true,
        description: "Window seconds",
        defaultValue: "60",
      },
    ],
    description: "Rolling moving average over a time window",
    examples: ["movingAvg(temperature, 60)"],
    tags: ["reactive"],
    pack: "core",
    docAnchor: "",
  },
];

export async function mockAuthConfig(
  page: Page,
  mode: "local" | "oidc" = "local",
  options?: { mfaEnabled?: boolean; mfaRequiredForAdmin?: boolean }
) {
  const handler = (route: Route) =>
    json(route, {
      mode,
      localLoginEnabled: mode === "local",
      mfaEnabled: options?.mfaEnabled ?? false,
      mfaRequiredForAdmin: options?.mfaRequiredForAdmin ?? false,
      oidc: mode === "oidc" ? { issuer: "https://keycloak.example/realms/ispf", clientId: "web-console" } : undefined,
    });
  await page.route("**/api/v1/auth/config", handler);
  await page.route("**/hmi/api/v1/auth/config", handler);
}

export interface MockFaceplateGate {
  parentPath: string;
  total: number;
  faceplatePath: string;
  faceplateLayout: {
    columns?: number;
    rowHeight?: number;
    widgets: unknown[];
  };
  /** Session role that receives the alarm event and the alarm variable. */
  alarmRole: string;
  samplePath: string;
  sampleLevel: number;
}

export interface MockAuthenticatedApiOptions {
  session?: MockAuthSession;
  dashboardLayout?: {
    columns?: number;
    rowHeight?: number;
    widgets: unknown[];
  };
  faceplate?: MockFaceplateGate;
}

function normalizeMockApiPathname(pathname: string): string {
  return pathname.startsWith("/hmi/") ? pathname.slice("/hmi".length) : pathname;
}

/** Single dispatcher avoids Playwright glob overlap (`objects?*` vs `by-path/editor`). */
export async function mockAuthenticatedApi(
  page: Page,
  options: MockAuthenticatedApiOptions | MockAuthSession = MOCK_ADMIN_SESSION,
) {
  const opts: MockAuthenticatedApiOptions =
    "token" in (options as MockAuthSession)
      ? { session: options as MockAuthSession }
      : (options as MockAuthenticatedApiOptions);
  const session = opts.session ?? MOCK_ADMIN_SESSION;
  const layout = opts.dashboardLayout
    ? { columns: 84, rowHeight: 8, ...opts.dashboardLayout }
    : MOCK_DASHBOARD_LAYOUT;
  const dashboardView = {
    path: MOCK_DASHBOARD_PATH,
    title: "Ops board",
    refreshIntervalMs: 5000,
    layoutJson: JSON.stringify(layout),
    layout,
  };
  const faceplate = opts.faceplate;
  const faceplateView = faceplate
    ? {
        path: faceplate.faceplatePath,
        title: "Unit faceplate",
        refreshIntervalMs: 5000,
        layoutJson: JSON.stringify(faceplate.faceplateLayout),
        layout: { columns: 84, rowHeight: 8, ...faceplate.faceplateLayout },
      }
    : null;
  const seesAlarm = Boolean(faceplate && session.roles.includes(faceplate.alarmRole));
  const faceplateVariables = (path: string) => {
    if (!faceplate || path !== faceplate.samplePath) {
      return null;
    }
    const level = {
      name: "level",
      value: {
        schema: { name: "level", fields: [{ name: "value", type: "DOUBLE" }] },
        rows: [{ value: faceplate.sampleLevel }],
      },
      readable: true,
      writable: true,
      updatedAt: NOW,
      historyEnabled: false,
      historyRetentionDays: null,
    };
    if (!seesAlarm) {
      return [level];
    }
    return [
      level,
      {
        name: "alarm",
        value: {
          schema: { name: "alarm", fields: [{ name: "value", type: "STRING" }] },
          rows: [{ value: "ACTIVE" }],
        },
        readable: true,
        writable: false,
        readRoles: [faceplate.alarmRole],
        updatedAt: NOW,
        historyEnabled: false,
        historyRetentionDays: null,
      },
    ];
  };

  await mockAuthConfig(page);

  await page.route("**/api/v1/**", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const { pathname, searchParams } = url;
    const apiPath = normalizeMockApiPathname(pathname);

    if (faceplate && apiPath.startsWith("/api/v1/objects/variables/batch")) {
      return json(route, {});
    }

    if (apiPath === "/api/v1/dashboards/by-path/context" && request.method() === "PUT") {
      const emptyContext = { selection: {}, params: {}, widgets: {} };
      return json(route, {
        path: searchParams.get("path"),
        context: emptyContext,
        contextJson: JSON.stringify(emptyContext),
      });
    }

    if (request.method() !== "GET") {
      return json(route, { message: "mock not implemented" }, 501);
    }

    switch (apiPath) {
      case "/api/v1/auth/me":
        return json(route, {
          authenticated: true,
          principal: session.username,
          roles: session.roles,
          timeZone: "UTC",
        });
      case "/api/v1/auth/login":
        return json(route, {
          token: session.token,
          username: session.username,
          displayName: session.displayName,
          roles: session.roles,
        });
      case "/api/v1/info":
        return json(route, {
          name: "ISPF",
          shortName: "ISPF",
          version: "0.9.33-e2e",
          timestamp: NOW,
          javaVersion: "25",
          springBootVersion: "3.4.0",
          capabilities: [],
        });
      case "/api/v1/platform/metrics":
        return json(route, {
          timestamp: NOW,
          sections: [
            {
              id: "runtime",
              title: "Runtime",
              values: { uptimeSeconds: 3600, heapUsedMb: 256 },
            },
          ],
        });
      case "/api/v1/platform/analytics/catalog":
        return json(route, MOCK_ANALYTICS_CATALOG);
      case "/api/v1/platform/license":
        return json(route, {
          installationId: "e2e-installation-id",
          enforce: false,
          mode: "community",
          tier: null,
          expiresAt: null,
          valid: true,
          message: "AGPL community mode (e2e mock)",
        });
      case "/api/v1/platform/storage/health":
        return json(route, {
          timestamp: NOW,
          backends: [
            {
              id: "relational",
              role: "relational",
              store: "jdbc",
              engine: "h2",
              endpoint: null,
              connected: true,
              connectionError: null,
              recordCount: null,
              retentionDays: null,
              details: {},
            },
            {
              id: "variableHistory",
              role: "variableHistory",
              store: "jdbc",
              engine: "h2",
              endpoint: null,
              connected: true,
              connectionError: null,
              recordCount: 0,
              retentionDays: 30,
              details: {},
            },
            {
              id: "eventJournal",
              role: "eventJournal",
              store: "jdbc",
              engine: "h2",
              endpoint: null,
              connected: true,
              connectionError: null,
              recordCount: 0,
              retentionDays: null,
              details: {},
            },
            {
              id: "redis",
              role: "redis",
              store: "disabled",
              engine: "none",
              endpoint: null,
              connected: false,
              connectionError: null,
              recordCount: null,
              retentionDays: null,
              details: {},
            },
          ],
        });
      case "/api/v1/platform/automation-index/stats":
        return json(route, {
          alertRulesIndexed: 0,
          correlatorsIndexed: 0,
          workflowTriggersIndexed: 0,
          lastRebuildAt: null,
        });
      case "/api/v1/platform/redis/health":
        return json(route, {
          enabled: false,
          connected: false,
          host: null,
          port: null,
          correlatorWindowsEnabled: false,
          correlatorWindowStore: "jdbc",
          aclCacheBackend: "local",
          objectAclTtlSeconds: 60,
          contextPackTtlSeconds: 60,
          platformBriefingTtlSeconds: 60,
          correlatorWindowKeys: null,
          connectionError: null,
        });
      case "/api/v1/platform/cluster/health":
        return json(route, {
          clusterEnabled: false,
          driverOwnershipEnabled: false,
          replicaId: "e2e-local",
          heldDriverLocks: 0,
          heldDevicePaths: [],
          driverLockTtlSeconds: 30,
          natsEnabled: false,
          natsReplicaEventsEnabled: false,
          nodes: [
            {
              replicaId: "e2e-local",
              status: "UP",
              version: "0.0.0-e2e",
              environment: "test",
              javaVersion: "21",
              startedAt: null,
              lastHeartbeatAt: new Date().toISOString(),
              heldDriverLocks: 0,
              self: true,
            },
          ],
          nodesUp: 1,
          nodesTotal: 1,
          timestamp: new Date().toISOString(),
        });
      case "/api/v1/platform/nats/health":
        return json(route, {
          enabled: false,
          connected: false,
          url: null,
          jetStreamEnabled: false,
          jetStreamReady: false,
          streamMessages: null,
          streamBytes: null,
          consumerPending: null,
          connectionError: null,
        });
      case "/api/v1/platform/reports/health":
        return json(route, {
          libreOfficeAvailable: false,
          configuredPath: null,
          resolvedPath: null,
          timeoutSeconds: 60,
          pdfHint: "e2e mock",
        });
      case "/api/v1/platform/mcp/health":
        return json(route, {
          enabled: false,
          available: false,
          message: "e2e mock",
        });
      case "/api/v1/operator-apps":
        return json(route, [
          {
            appId: "e2e-operator",
            title: "E2E Operator",
            source: "operator-apps",
          },
          {
            appId: "demo",
            title: "Demo Application",
            source: "operator-apps",
          },
        ]);
      case "/api/v1/events":
        if (!seesAlarm || !faceplate) {
          return json(route, []);
        }
        return json(route, [
          {
            id: "tck-unit-alarm",
            objectPath: faceplate.samplePath,
            eventName: "high-temp",
            level: "WARNING",
            payload: { schema: { name: "alarm", fields: [] }, rows: [{ value: "ACTIVE" }] },
            timestamp: NOW,
          },
        ]);
      case "/api/v1/alert-rules":
        if (!seesAlarm || !faceplate) {
          return json(route, []);
        }
        return json(route, [
          {
            id: "tck-unit-high-temp",
            name: "Unit high temperature",
            objectPath: faceplate.samplePath,
            watchVariable: "level",
            conditionExpr: "value > 80",
            eventName: "high-temp",
            payloadVariable: null,
            enabled: true,
            edgeTrigger: false,
            lastConditionMet: true,
            latchedActive: true,
            createdAt: NOW,
            updatedAt: NOW,
          },
        ]);
      case "/api/v1/alarm-shelves":
        return json(route, []);
      case "/api/v1/objects/by-path/binding-rules": {
        const objectPath = searchParams.get("path");
        if (objectPath === MOCK_DEVICE_PATH || objectPath) {
          return json(route, []);
        }
        return json(route, []);
      }
      case "/api/v1/objects/by-path/variables": {
        const objectPath = searchParams.get("path");
        const faceplateRows = objectPath ? faceplateVariables(objectPath) : null;
        if (faceplateRows) {
          return json(route, faceplateRows);
        }
        if (objectPath === MOCK_DEVICE_PATH) {
          return json(route, MOCK_DEVICE_EDITOR.variables);
        }
        return json(route, []);
      }
      case "/api/v1/objects/by-path/editor": {
        const objectPath = searchParams.get("path");
        if (objectPath === MOCK_DEVICE_PATH) {
          return json(route, MOCK_DEVICE_EDITOR);
        }
        if (objectPath === MOCK_DASHBOARD_PATH) {
          return json(route, {
            object: mockObject(MOCK_DASHBOARD_PATH, "DASHBOARD", "Ops board"),
            variables: [],
            events: [],
            functions: [],
          });
        }
        const summary = ALL_MOCK_OBJECTS.find((obj) => obj.path === objectPath);
        if (summary) {
          return json(route, {
            object: summary,
            variables: [],
            events: [],
            functions: [],
          });
        }
        return json(route, { message: "not found" }, 404);
      }
      case "/api/v1/objects/by-path": {
        const objectPath = searchParams.get("path");
        const found = ALL_MOCK_OBJECTS.find((obj) => obj.path === objectPath);
        if (found) {
          return json(route, found);
        }
        return json(route, { message: "not found" }, 404);
      }
      case "/api/v1/dashboards/by-path": {
        const dashboardPath = searchParams.get("path");
        if (faceplateView && dashboardPath === faceplateView.path) {
          return json(route, faceplateView);
        }
        if (dashboardPath === MOCK_DASHBOARD_PATH) {
          return json(route, dashboardView);
        }
        if (dashboardPath === MOCK_DEMO_SENSOR_DASHBOARD_PATH) {
          return json(route, MOCK_DEMO_SENSOR_DASHBOARD_VIEW);
        }
        return json(route, { message: "not found" }, 404);
      }
      case "/api/v1/objects": {
        const parent = searchParams.get("parent") ?? "";
        if (faceplate && parent === faceplate.parentPath && searchParams.has("offset")) {
          const offset = Number(searchParams.get("offset") ?? "0");
          const limit = Number(searchParams.get("limit") ?? "50");
          const end = Math.min(faceplate.total, offset + limit);
          const items = [];
          for (let index = offset; index < end; index += 1) {
            const name = `unit-${String(index).padStart(4, "0")}`;
            items.push(mockObject(`${parent}.${name}`, "CUSTOM", name));
          }
          return json(route, items, 200, { "X-Total-Count": String(faceplate.total) });
        }
        if (!parent) {
          return json(route, FLAT_MOCK_TREE);
        }
        if (parent === "root") {
          return json(route, FLAT_MOCK_TREE);
        }
        return json(route, TREE_CHILDREN[parent] ?? []);
      }
      default:
        break;
    }

    if (apiPath.startsWith("/api/v1/platform/binding-invocations")) {
      return json(route, []);
    }

    if (apiPath.startsWith("/api/v1/platform/binding-audit-status")) {
      return json(route, {
        masterEnabled: false,
        objectEnabled: false,
        enabled: false,
      });
    }

    if (apiPath.startsWith("/api/v1/platform/runtime-settings")) {
      if (apiPath.endsWith("/restart")) {
        return json(route, {
          accepted: false,
          delayMs: 0,
          mode: "disabled",
          message: "e2e",
        });
      }
      return json(route, { settingsFile: "./data/runtime-settings.properties", sections: [] });
    }

    if (apiPath.startsWith("/api/v1/platform/update/")) {
      return json(route, {
        checkEnabled: false,
        applyEnabled: false,
        currentVersion: "0.9.33-e2e",
        latestVersion: null,
        updateAvailable: false,
        releaseName: null,
        releaseUrl: null,
        releaseNotes: null,
        publishedAt: null,
        checkedAt: null,
        checkError: null,
        applyState: "idle",
        applyMessage: null,
        applyStartedAt: null,
      });
    }

    if (apiPath === "/api/v1/dashboards/by-path/context") {
      const dashboardPath = searchParams.get("path");
      if (
        dashboardPath === MOCK_DASHBOARD_PATH
        || dashboardPath === MOCK_DEMO_SENSOR_DASHBOARD_PATH
        || dashboardPath === faceplate?.faceplatePath
      ) {
        const emptyCtx = { selection: {}, params: {}, widgets: {} };
        return json(route, {
          path: dashboardPath,
          context: emptyCtx,
          contextJson: JSON.stringify(emptyCtx),
        });
      }
      return json(route, { message: "not found" }, 404);
    }

    if (apiPath.startsWith("/api/v1/objects/leases")) {
      return json(route, []);
    }

    const analyticsCatalogMatch = apiPath.match(/^\/api\/v1\/platform\/analytics\/catalog\/([^/]+)$/);
    if (analyticsCatalogMatch) {
      const entry = MOCK_ANALYTICS_CATALOG.find((item) => item.id === analyticsCatalogMatch[1]);
      if (entry) {
        return json(route, entry);
      }
      return json(route, { message: "not found" }, 404);
    }

    if (apiPath === "/api/v1/operator-apps/e2e-operator/ui") {
      return json(route, MOCK_E2E_OPERATOR_UI);
    }

    // demo has no platform UI — OperatorView falls through to public demo.manifest.json
    // (multi-screen nav: Temperature trend, Готовые позиции, …).
    if (/^\/api\/v1\/operator-apps\/[^/]+\/ui$/.test(apiPath)) {
      return json(route, { message: "not found" }, 404);
    }

    if (apiPath.startsWith("/api/v1/applications/")) {
      if (
        apiPath.includes("/operator-manifest")
        || apiPath.includes("/operator-ui")
        || apiPath.includes("/hmi-ui")
        || apiPath.includes("/reports/")
      ) {
        return json(route, { message: "not found" }, 404);
      }
      return json(route, []);
    }

    if (apiPath.startsWith("/api/v1/ai/")) {
      switch (apiPath) {
        case "/api/v1/ai/provider":
          return json(route, {
            enabled: false,
            providerId: "e2e-mock",
            available: false,
            reason: "e2e-mock",
          });
        case "/api/v1/ai/tools/context-pack":
          return json(route, {
            contextPackVersion: "e2e-mock",
            platformVersion: "0.9.33-e2e",
            exampleCount: 0,
          });
        case "/api/v1/ai/agent/tools":
          return json(route, { tools: [] });
        default:
          return json(route, { message: "mock not implemented" }, 501);
      }
    }

    return json(route, []);
  });
}

export async function seedAuthSession(
  page: Page,
  session: MockAuthSession = MOCK_ADMIN_SESSION,
  options?: { selectedPath?: string },
) {
  await page.addInitScript(({ stored, selectedPath }) => {
    // Prefer sessionStorage (canonical); keep localStorage migration path clear.
    sessionStorage.setItem("ispf-auth-session", JSON.stringify(stored));
    localStorage.removeItem("ispf-auth-session");
    sessionStorage.removeItem("ispf-tree-expanded-paths");
    sessionStorage.removeItem("ispf:ui:active-tab:system");
    sessionStorage.setItem("ispf-tree-selected-path", selectedPath ?? "root.platform");
  }, { stored: session, selectedPath: options?.selectedPath });
}

export async function openSystemMetricsTab(page: Page) {
  const metricsLoaded = page.waitForResponse(
    (response) => response.url().includes("/api/v1/platform/metrics") && response.ok(),
    { timeout: 15_000 },
  );
  await page.getByTestId("workspace-tab-system").click();
  await page.locator("nav.system-nav").getByRole("button", { name: "Metrics", exact: true }).click();
  await metricsLoaded;
}

export async function waitForAdminExplorer(page: Page) {
  await expect(page.getByText("Admin console")).toBeVisible();
  await expect(page.locator(".tree-label", { hasText: "Platform" })).toBeVisible();
}

export async function expandTreeTo(page: Page, label: string) {
  await waitForAdminExplorer(page);
  const labelLocator = page.locator(".tree-label", { hasText: label });
  await expect(labelLocator).toBeVisible({ timeout: 15_000 });
  const row = page.locator(".tree-row").filter({ has: labelLocator });
  const toggle = row.locator(".tree-toggle");
  const glyph = await toggle.textContent();
  if (glyph?.includes("▸")) {
    const childrenLoaded = page.waitForResponse(
      (response) =>
        response.url().includes("/api/v1/objects")
        && response.url().includes("parent=")
        && response.ok(),
    );
    await toggle.click();
    await childrenLoaded;
  }
}

export function waitForObjectEditor(page: Page, objectPath: string) {
  return page.waitForResponse(
    (response) =>
      response.url().includes("/api/v1/objects/by-path/editor")
      && response.url().includes(encodeURIComponent(objectPath))
      && response.ok(),
    { timeout: 15_000 },
  );
}

export function waitForDashboardLoad(page: Page, dashboardPath: string) {
  return page.waitForResponse(
    (response) =>
      response.url().includes("/api/v1/dashboards/by-path")
      && response.url().includes(encodeURIComponent(dashboardPath))
      && response.ok(),
    { timeout: 15_000 },
  );
}

export async function selectTreeObjectByLabel(page: Page, label: string) {
  const labelLocator = page.locator(".tree-label", { hasText: label });
  await expect(labelLocator).toBeVisible({ timeout: 15_000 });
  await page.locator(".tree-row").filter({ has: labelLocator }).click();
}

export async function doubleClickTreeObjectByLabel(page: Page, label: string) {
  const labelLocator = page.locator(".tree-label", { hasText: label });
  await expect(labelLocator).toBeVisible({ timeout: 15_000 });
  await page.locator(".tree-row").filter({ has: labelLocator }).dblclick();
}
