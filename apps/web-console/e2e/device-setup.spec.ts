import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, MOCK_DEVICE_PATH, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

const driver = { id: "virtual", name: "Test simulator", maturity: "PRODUCTION", configurationSchema: { periodSec: "2" } };
const stopped = { driverId: "virtual", status: "STOPPED", connected: false, lastError: null, pollIntervalMs: 5000 };

test.beforeEach(async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  await page.route("**/api/v1/drivers", route => route.fulfill({ json: [driver] }));
  await page.route("**/drivers/runtime/status?*", route => route.fulfill({ json: stopped }));
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Devices");
});

test("device setup validates settings and separates creation from connectivity", async ({ page }) => {
  const submitted: unknown[] = [];
  await page.route("**/api/v1/objects", route => {
    if (route.request().method() !== "POST") return route.fallback();
    submitted.push(route.request().postDataJSON());
    return route.fulfill({ json: { path: "root.platform.devices.unit-test", type: "DEVICE" } });
  });
  await selectTreeObjectByLabel(page, "Devices");
  await page.locator("#admin-create-trigger").click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel(/Name \(path segment\)/).fill("unit-test");
  const next = dialog.getByRole("button", { name: "Next" });
  await next.dblclick();
  await dialog.getByLabel("periodSec").fill("15");
  await dialog.getByRole("button", { name: "JSON", exact: true }).click();
  const json = dialog.getByRole("textbox", { name: "Driver settings" });
  await json.fill("[");
  await expect(next).toBeDisabled();
  await json.fill('{"periodSec":"15"}');
  await dialog.getByRole("checkbox", { name: "Start driver automatically" }).uncheck();
  await next.click();
  await dialog.getByRole("button", { name: "Back" }).click();
  await expect(dialog.getByLabel("periodSec")).toHaveValue("15");
  await next.click();
  expect(submitted).toHaveLength(0);
  await dialog.getByRole("button", { name: "Create", exact: true }).click();
  await expect(dialog.getByText("Device created")).toBeVisible();
  await expect(dialog.getByText(/Driver stopped/)).toBeVisible();
  await page.route("**/drivers/runtime/status?*", route => route.fulfill({
    json: { ...stopped, status: "RUNNING", connected: true },
  }));
  await dialog.getByRole("button", { name: "Check again" }).click();
  await expect(dialog.getByText("Driver running and connected.")).toBeVisible();
  expect(submitted).toEqual([expect.objectContaining({
    name: "unit-test", type: "DEVICE", driverId: "virtual", driverPollIntervalMs: 5000,
    driverConfiguration: { periodSec: "15" }, autoStartDriver: false,
  })]);
});

test("a successful HTTP poll with a stopped driver is not reported as a good connection", async ({ page }) => {
  await page.route("**/objects/by-path/variables?*", route => {
    if (new URL(route.request().url()).searchParams.get("path") !== MOCK_DEVICE_PATH) return route.fallback();
    return route.fulfill({ json: [
      { name: "driverId", value: { schema: { fields: [{ name: "value", type: "STRING" }] }, rows: [{ value: "virtual" }] } },
    ] });
  });
  await page.route("**/drivers/runtime/poll?*", route => route.fulfill({ json: stopped }));
  await selectTreeObjectByLabel(page, "Lab sensor");
  await page.getByRole("button", { name: "Driver", exact: true }).click();
  const panel = page.locator(".driver-panel");
  await panel.getByRole("button", { name: "Check connection and read points" }).click();
  await expect(panel.getByText(/Driver stopped/)).toBeVisible();
  await expect(panel.getByText(/Driver running and connected/)).toHaveCount(0);
});

test("creation is not repeated when a driver reports a connection error", async ({ page }) => {
  let creates = 0;
  await page.route("**/api/v1/objects", route => {
    if (route.request().method() !== "POST") return route.fallback();
    creates++;
    return route.fulfill({ json: { path: "root.platform.devices.failed", type: "DEVICE" } });
  });
  await page.route("**/drivers/runtime/status?*", route => route.fulfill({
    json: { ...stopped, status: "ERROR", lastError: "Connection failed" },
  }));
  await selectTreeObjectByLabel(page, "Devices");
  await page.locator("#admin-create-trigger").click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel(/Name \(path segment\)/).fill("failed");
  const next = dialog.getByRole("button", { name: "Next" });
  await next.click();
  const interval = dialog.getByRole("spinbutton");
  await interval.fill("");
  await expect(next).toBeDisabled();
  await interval.fill("5000");
  await next.click();
  await dialog.getByRole("button", { name: "Create", exact: true }).click();
  await expect(dialog.getByText("Device created")).toBeVisible();
  await expect(dialog.getByText(/Driver reported an error/)).toBeVisible();
  await expect(dialog.getByRole("button", { name: "Create", exact: true })).toHaveCount(0);
  expect(creates).toBe(1);
});
