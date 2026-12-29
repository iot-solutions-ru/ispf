import { writeFile } from "node:fs/promises";
import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

test("apply parameters explicitly, export and preview without saving", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const definition = {
    path: "root.platform.reports.shift", title: "Shift report", reportType: "",
    dataSourcePath: "root.platform.data-sources.demo", query: "SELECT name FROM stations WHERE status = ?",
    columns: [{ field: "Name", label: "Station" }], parameters: ["status"], defaultParameters: { status: "ok" },
    maxRows: 1000, refreshIntervalMs: 60000, hasTemplate: false,
  };
  const result = { ...definition, rows: [{ name: "North" }, { name: "South" }], rowCount: 2, truncated: false };
  const runs: string[] = [];
  let exported = "";
  let saves = 0;
  await page.route("**/api/v1/info", route => route.fulfill({ json: { jobConsumerActive: false } }));
  await page.route("**/reports/by-path?*", route => route.fulfill({ json: definition }));
  await page.route("**/reports/by-path/definition?*", route => {
    saves++;
    return route.fulfill({ json: definition });
  });
  await page.route("**/reports/by-path/run?*", route => {
    runs.push(route.request().postDataJSON().parameters.status);
    return route.fulfill({ json: result });
  });
  await page.route("**/reports/by-path/export?*", route => {
    exported = new URL(route.request().url()).searchParams.get("status") ?? "";
    return route.fulfill({ body: "Station\nNorth\nSouth" });
  });
  await page.route("**/reports/by-path/preview?*", route => route.fulfill({ json: result }));
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Reports");
  await selectTreeObjectByLabel(page, "Shift report");
  await page.getByRole("button", { name: "Editor", exact: true }).click();
  const panel = page.locator(".report-workspace");
  await expect(panel.getByText("Station", { exact: true })).toBeVisible();
  await panel.getByPlaceholder("Search results").fill("north");
  await expect(panel.getByText("South")).toHaveCount(0);
  const receive = page.waitForEvent("download");
  await panel.getByRole("button", { name: "Save snapshot" }).click();
  const file = await receive;
  expect(file.suggestedFilename()).toMatch(/^report-.*\.html$/);
  const html = await (await import("node:fs/promises")).readFile(await file.path(), "utf8");
  expect(html).toContain("<td>North</td>");
  expect(html).not.toContain("South");
  expect(exported).toBe("");
  await panel.locator(".report-params input").fill("offline");
  await expect(panel.getByRole("button", { name: "Save snapshot" })).toHaveCount(0);
  expect(runs).toEqual(["ok"]);
  const download = panel.locator(".report-export-controls button");
  await expect(download).toBeDisabled();
  await panel.getByRole("button", { name: "Run", exact: true }).click();
  await download.click();
  expect(runs).toEqual(["ok", "offline"]);
  await expect.poll(() => exported).toBe("offline");
  await panel.getByRole("button", { name: "Edit", exact: true }).click();
  const request = page.waitForRequest("**/reports/by-path/preview?*");
  await panel.getByRole("button", { name: "Preview draft" }).click();
  expect((await request).postDataJSON().sql.query).toBe(definition.query);
  await expect(panel.getByText("South")).toBeVisible();
  await panel.getByRole("button", { name: "+ Parameter" }).click();
  await expect(panel.getByText("South")).toHaveCount(0);
  expect(saves).toBe(0);
  await page.route("**/reports/by-path/template?*", route =>
    route.fulfill({ status: 400, json: { message: "Invalid Band1 template. Unknown report fields: COST" } }));
  await panel.getByText("Report template", { exact: true }).click();
  await panel.getByRole("checkbox", { name: /strict validation/ }).check();
  const upload = page.waitForRequest("**/reports/by-path/template?*");
  await panel.locator('input[type="file"]').setInputFiles({
    name: "form.xls", mimeType: "application/vnd.ms-excel", buffer: Buffer.from("test upload"),
  });
  expect(new URL((await upload).url()).searchParams.get("strict")).toBe("true");
  await expect(panel.getByText(/Unknown report fields: COST/)).toBeVisible();
});

test("archive runs once with applied parameters and reopens stored rows for export", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const path = "root.platform.reports.shift";
  const definition = {
    path, title: "Shift report", reportType: "", dataSourcePath: "root.platform.data-sources.demo",
    query: "SELECT name FROM stations WHERE status = ?", parameters: ["status"], defaultParameters: { status: "ok" },
    columns: [{ field: "name", label: "Station" }], maxRows: 1000, refreshIntervalMs: 0, hasTemplate: false,
  };
  const entry = { id: "stored", createdAt: Date.now(), expiresAt: Date.now() + 86400000, rowCount: 1, truncated: false };
  let runs = 0;
  let archives = 0;
  let exports = 0;
  await page.route("**/api/v1/info", route => route.fulfill({ json: { jobConsumerActive: false } }));
  await page.route("**/reports/by-path?*", route => route.fulfill({ json: definition }));
  await page.route("**/reports/by-path/run?*", route => {
    runs++;
    return route.fulfill({ json: { ...definition, rows: [{ name: "Live" }], rowCount: 1 } });
  });
  await page.route("**/reports/by-path/archive?*", route => {
    if (route.request().method() === "POST") {
      expect(route.request().postDataJSON().parameters).toEqual({ status: "ok" });
      archives++;
      return route.fulfill({ json: entry });
    }
    return route.fulfill({ json: archives ? [entry] : [] });
  });
  let deliveries = 0;
  let renders = 0;
  await page.route("**/reports/by-path/archive/stored/render?*", route => {
    renders++;
    return route.fulfill({ json: { ready: true } });
  });
  await page.route("**/reports/by-path/archive/stored/notify?*", route => {
    deliveries++;
    return route.fulfill({ json: { notified: true } });
  });
  await page.route("**/reports/by-path/archive/stored?*", route =>
    route.fulfill({ json: { ...definition, scheduled: { format: "XLSX", ready: renders > 0, canNotify: renders > 0 }, rows: [{ name: "Archived station" }], rowCount: 1 } }));
  await page.route("**/reports/by-path/archive/stored/export?*", route => {
    exports++;
    return route.fulfill({ body: "stored" });
  });
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Reports");
  await selectTreeObjectByLabel(page, "Shift report");
  await page.getByRole("button", { name: "Editor", exact: true }).click();
  await expect(page.getByText("Live", { exact: true })).toBeVisible();
  const open = page.getByRole("button", { name: "Archive", exact: true });
  await open.click();
  const drawer = page.getByRole("dialog");
  await expect(drawer.getByText("No archived runs yet")).toBeVisible();
  await drawer.getByRole("button", { name: "Run and archive" }).click();
  await expect(drawer.getByText("Archived station")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(drawer).toBeHidden();
  await open.click();
  await expect(drawer.getByText("Archived station")).toBeVisible();
  const file = page.waitForEvent("download");
  await drawer.locator(".report-export-controls button").click();
  await file;
  await drawer.getByRole("button", { name: "Render file from snapshot" }).click();
  await drawer.getByRole("button", { name: "Resend notification" }).click();
  await expect(drawer.getByText("Webhook accepted the notification")).toBeVisible();
  expect([runs, archives, exports, deliveries, renders]).toEqual([1, 1, 1, 1, 1]);
});

test("reorder columns, preview a grouped total, save and filter details", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  let definition = {
    path: "root.platform.reports.shift", title: "Shift report", reportType: "",
    dataSourcePath: "root.platform.data-sources.demo", query: "SELECT name, power FROM stations",
    columns: [{ field: "name", label: "Station" }, { field: "power", label: "Power" }],
    parameters: [], defaultParameters: {}, maxRows: 1000, refreshIntervalMs: 60000,
    hasTemplate: false, layout: '{"pageSize":"A4"}',
  };
  const summary = { label: "Power (kW)", groupLabel: "Station", totalLabel: "Total", total: "3.50",
    rows: [{ group: "North", value: "1.25" }, { group: "South", value: "2.25" }], decimals: 2 };
  const data = { rows: [{ name: "North", power: 1.25 }, { name: "South", power: 2.25 }], rowCount: 2 };
  await page.route("**/api/v1/info", route => route.fulfill({ json: { jobConsumerActive: false } }));
  await page.route("**/reports/by-path?*", route => route.fulfill({ json: definition }));
  await page.route("**/reports/by-path/run?*", route => route.fulfill({ json: { ...definition, ...data,
    page: JSON.parse(definition.layout).ispfPageV1,
    summary: JSON.parse(definition.layout).ispfSummaryV1 ? summary : undefined } }));
  await page.route("**/reports/by-path/preview?*", route => route.fulfill({ json: { ...definition, ...data, summary } }));
  await page.route("**/reports/by-path/definition?*", route => {
    definition = { ...definition, ...route.request().postDataJSON() };
    return route.fulfill({ json: definition });
  });
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Reports");
  await selectTreeObjectByLabel(page, "Shift report");
  await page.getByRole("button", { name: "Editor", exact: true }).click();
  const panel = page.locator(".report-workspace");
  await panel.getByRole("button", { name: "Edit", exact: true }).click();
  await panel.getByRole("checkbox", { name: "Summary and totals" }).check();
  await panel.getByLabel("Group by").selectOption("name");
  await panel.getByLabel("Calculation").selectOption("sum");
  await panel.getByLabel("Metric heading").fill("Power (kW)");
  await panel.getByRole("button", { name: "Move up Power" }).click();
  const request = page.waitForRequest("**/reports/by-path/preview?*");
  await panel.getByRole("button", { name: "Preview draft" }).click();
  const draft = (await request).postDataJSON().sql;
  expect(draft.columns[0].field).toBe("power");
  expect(JSON.parse(draft.layout)).toMatchObject({ pageSize: "A4",
    ispfSummaryV1: { group: "name", operation: "sum", field: "power", label: "Power (kW)" } });
  await expect(panel.getByText("3.50")).toBeVisible();
  await panel.getByRole("button", { name: "Layout designer" }).click();
  const dialog = page.getByRole("dialog", { name: "Layout designer" });
  await expect(dialog.getByRole("button", { name: "Apply" })).toBeEnabled();
  await dialog.locator(".rp-palette").getByRole("button", { name: "Bar chart" }).click();
  await dialog.getByLabel("First groups").selectOption("5");
  await expect(dialog.locator(".rp-bar")).toHaveCount(2);
  const palette = dialog.locator(".rp-palette");
  await palette.getByRole("button", { name: "Line chart" }).click();
  await dialog.getByLabel("X axis").selectOption("order");
  await expect(dialog.locator(".rp-plot circle")).toHaveCount(2);
  await palette.getByRole("button", { name: "KPI card" }).click();
  await dialog.getByLabel("Indicator").selectOption("max");
  await dialog.getByLabel("Highlight").selectOption("above");
  await dialog.getByRole("spinbutton").clear();
  await expect(dialog.getByRole("button", { name: "Apply" })).toBeDisabled();
  await dialog.getByRole("spinbutton").fill("2");
  await dialog.getByRole("button", { name: "Undo" }).click();
  await expect(dialog.getByRole("spinbutton")).toHaveValue("");
  await dialog.getByRole("button", { name: "Redo" }).click();
  await expect(dialog.getByRole("spinbutton")).toHaveValue("2");
  await expect(dialog.locator(".rp-card.rp-alert")).toContainText("2.25");
  await palette.getByRole("button", { name: "Page break" }).click();
  await dialog.locator(".rp-tile[data-kind=details]").click();
  await dialog.getByLabel("Highlight").selectOption("above");
  await dialog.getByRole("spinbutton").fill("2");
  await expect(dialog.locator("td.rp-alert")).toHaveCount(1);
  await dialog.getByRole("button", { name: "Apply" }).click();
  await expect(dialog).toBeHidden();
  expect(definition.layout).toBe('{"pageSize":"A4"}');
  await panel.getByRole("button", { name: "Save", exact: true }).click();
  await expect(panel.getByRole("button", { name: "Edit", exact: true })).toBeVisible();
  expect(JSON.parse(definition.layout)).toMatchObject({ ...JSON.parse(draft.layout),
    ispfPageV1: expect.arrayContaining([expect.objectContaining({ kind: "chart", limit: "5" })]) });
  await expect(panel.locator(".rp-bar")).toHaveCount(2);
  await expect(panel.locator(".rp-plot circle")).toHaveCount(2);
  await expect(panel.locator(".rp-card.rp-alert")).toContainText("2.25");
  await expect(panel.locator(".rp-break")).toHaveCount(1);
  await expect(panel.locator("td.rp-alert")).toHaveCount(1);
  await expect(panel.getByText("3.50")).toBeVisible();
  await panel.getByPlaceholder("Search results").fill("North");
  await expect(panel.getByText("3.50")).toHaveCount(0);
  await expect(panel.locator(".rp-bar")).toHaveCount(0);
  await expect(panel.locator(".rp-card,.rp-plot")).toHaveCount(0);
  await panel.getByRole("button", { name: "Edit", exact: true }).click();
  await panel.getByRole("button", { name: "Layout designer" }).click();
  await dialog.locator(".rp-tile[data-kind=kpi]").click();
  await expect(dialog.getByRole("spinbutton")).toHaveValue("2");
  await dialog.getByRole("button", { name: "Cancel" }).click();
});

test("design a page by dragging blocks and reopen the saved layout", async ({ page }, testInfo) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  let definition = {
    path: "root.platform.reports.shift", title: "Shift report", reportType: "",
    dataSourcePath: "root.platform.data-sources.demo", query: "SELECT name FROM stations",
    columns: [{ field: "name", label: "Station" }], parameters: [], defaultParameters: {},
    maxRows: 1000, refreshIntervalMs: 60000, hasTemplate: false, layout: '{"pageSize":"A4"}',
  };
  const rows = [{ name: "North" }, { name: "South" }];
  await page.route("**/api/v1/info", route => route.fulfill({ json: { jobConsumerActive: false } }));
  await page.route("**/reports/by-path?*", route => route.fulfill({ json: definition }));
  await page.route("**/reports/by-path/run?*", route => route.fulfill({ json: { ...definition,
    rows, rowCount: rows.length, page: JSON.parse(definition.layout).ispfPageV1 } }));
  await page.route("**/reports/by-path/preview?*", route => route.fulfill({ json: { ...definition,
    rows, rowCount: rows.length, page: JSON.parse(route.request().postDataJSON().sql.layout || "{}").ispfPageV1 } }));
  await page.route("**/reports/by-path/definition?*", route => {
    definition = { ...definition, ...route.request().postDataJSON() };
    return route.fulfill({ json: definition });
  });
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Reports");
  await selectTreeObjectByLabel(page, "Shift report");
  await page.getByRole("button", { name: "Editor", exact: true }).click();
  const panel = page.locator(".report-workspace");
  const edit = panel.getByRole("button", { name: "Edit", exact: true });
  const designer = panel.getByRole("button", { name: "Layout designer" });
  await edit.click();
  await panel.getByRole("button", { name: "Preview draft" }).click();
  await expect(panel.getByText("North")).toBeVisible();
  await designer.click();
  const dialog = page.getByRole("dialog", { name: "Layout designer" });
  await expect(dialog.getByText("North")).toBeVisible();
  const palette = dialog.locator(".rp-palette");
  const table = dialog.locator('[data-kind="details"]');
  const text = palette.getByRole("button", { name: "Text" });
  await dialog.evaluate(async node => {
    await document.fonts.ready;
    await Promise.all(node.getAnimations({ subtree: true })
      .filter(animation => animation.effect?.getComputedTiming().iterations !== Infinity)
      .map(animation => animation.finished.catch(() => undefined)));
  });
  await table.scrollIntoViewIfNeeded();
  const bounds = await table.boundingBox();
  expect(bounds).toBeTruthy();
  const targetPosition = { x: Math.floor(bounds!.width / 2), y: Math.floor(bounds!.height / 4) };
  try {
    await text.dragTo(table, { targetPosition });
    await expect(dialog.locator(".rp-note")).toHaveCount(1);
  } catch (error) {
    try {
      const state = {
        targetPosition, before: bounds, after: await table.boundingBox({ timeout: 1000 }),
        source: await text.boundingBox({ timeout: 1000 }), dialog: await dialog.boundingBox({ timeout: 1000 }),
        fonts: await page.evaluate(() => document.fonts.status),
      };
      const path = testInfo.outputPath("report-drag.json");
      await writeFile(path, JSON.stringify(state));
      await testInfo.attach("report-drag", { path, contentType: "application/json" });
    } catch {
      // The dialog or page may already be gone. Preserve the original failure.
    }
    throw error;
  }
  await dialog.getByLabel("Block text").fill("Dispatch <12>");
  await dialog.getByRole("button", { name: "Teal" }).click();
  await dialog.getByRole("button", { name: "Center" }).click();
  await dialog.getByRole("button", { name: "Move down" }).click();
  await expect(dialog.locator(".rp-tile").last()).toContainText("Dispatch");
  await dialog.getByRole("button", { name: "Undo" }).click();
  await expect(dialog.locator(".rp-tile").last()).toHaveAttribute("data-kind", "details");
  await dialog.getByRole("button", { name: "Redo" }).click();
  await dialog.getByRole("button", { name: "Apply" }).click();
  await expect(dialog).toBeHidden();
  expect(definition.layout).toBe('{"pageSize":"A4"}');
  await panel.getByRole("button", { name: "Preview draft" }).click();
  await expect(panel.locator(".rp-note")).toHaveText("Dispatch <12>");
  await panel.getByRole("button", { name: "Save", exact: true }).click();
  await expect(edit).toBeVisible();
  expect(JSON.parse(definition.layout).pageSize).toBe("A4");
  await expect(panel.locator(".rp-note.rp-teal.rp-center")).toHaveText("Dispatch <12>");
  await edit.click();
  await designer.click();
  await expect(dialog.locator(".rp-tile").last()).toContainText("Dispatch <12>");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(dialog.getByRole("button", { name: "Apply" })).toBeInViewport();
  await expect.poll(() => dialog.evaluate(node => {
    const rect = node.getBoundingClientRect();
    return rect.left >= 0 && rect.right <= window.innerWidth && node.scrollWidth <= node.clientWidth;
  })).toBe(true);
});

test("configure a report using an existing platform schedule and keep JDBC field names readable", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  await page.route("**/api/v1/schedules", route => route.fulfill({ json: route.request().method() === "GET" ? [{
    schedule_id: "shift-1", app_id: "demo", enabled: true, interval_ms: 3600000, action_type: "invoke_function",
    action_json: '{"objectPath":"root.platform.demo","functionName":"run"}',
  }] : { status: "saved" } }));
  await page.goto("/?mode=admin&lang=en&workspace=system&section=schedules");
  await page.getByRole("row").filter({ hasText: "shift-1" }).getByRole("button", { name: "Edit" }).click();
  const panel = page.locator(".platform-schedules-form");
  await panel.getByText("invoke_function", { exact: true }).click();
  await page.locator(".ant-select-item-option-content").filter({ hasText: "Archive a report" }).click();
  await panel.locator("textarea").fill('{"objectPath":"root.platform.reports.shift","format":"PDF","notify":false}');
  await panel.getByLabel("Data period (min)").fill("0");
  await expect(panel.getByRole("button", { name: "Save schedule" })).toBeDisabled();
  await panel.getByLabel("Data period (min)").fill("");
  await expect(panel.getByRole("button", { name: "Save schedule" })).toBeEnabled();
  await panel.getByLabel("Data period (min)").fill("720");
  await panel.getByLabel("Offset from UTC (min)").fill("720");
  await expect(panel.getByRole("button", { name: "Save schedule" })).toBeDisabled();
  await panel.getByLabel("Offset from UTC (min)").fill("300");
  const request = page.waitForRequest(r => r.url().endsWith("/api/v1/schedules") && r.method() === "POST");
  await panel.getByRole("button", { name: "Save schedule" }).click();
  const payload = (await request).postDataJSON();
  expect(payload).toMatchObject({ scheduleId: "shift-1", appId: "demo", intervalMs: 3600000, action: { type: "archive_report" } });
  expect(JSON.parse(payload.action.json)).toMatchObject({ objectPath: "root.platform.reports.shift", format: "PDF", periodMinutes: 720, offsetMinutes: 300 });
});
