import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

test("apply parameters explicitly, export and preview without saving", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const definition = {
    path: "root.platform.reports.shift", title: "Shift report", reportType: "",
    dataSourcePath: "root.platform.data-sources.demo", query: "SELECT name FROM stations WHERE status = ?",
    columns: [{ field: "name", label: "Station" }], parameters: ["status"], defaultParameters: { status: "ok" },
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
  await page.route("**/reports/by-path/archive/stored?*", route =>
    route.fulfill({ json: { ...definition, rows: [{ name: "Archived station" }], rowCount: 1 } }));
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
  expect([runs, archives, exports]).toEqual([1, 1, 1]);
});
