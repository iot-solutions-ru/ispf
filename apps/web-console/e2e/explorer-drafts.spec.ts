import { test, expect } from "@playwright/test";
import {
  expandTreeTo, mockAuthenticatedApi, MOCK_DEVICE_PATH, seedAuthSession, selectTreeObjectByLabel,
} from "./fixtures/apiMocks";

test.beforeEach(async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Devices");
});

test("property edits survive navigation and can be reverted", async ({ page }) => {
  await selectTreeObjectByLabel(page, "Lab sensor");
  const name = page.locator(".properties-editor").getByLabel("Display name", { exact: true }).first();
  await expect(name).toHaveValue("Lab sensor");
  await name.fill("Local changes");
  await selectTreeObjectByLabel(page, "Devices");
  await page.getByTestId("workspace-tab-system").click();
  await page.getByTestId("workspace-tab-explorer").click();
  const drafts = page.locator("#tree-drafts");
  await drafts.selectOption(MOCK_DEVICE_PATH);
  await expect(page.locator(`.tree-row[title="${MOCK_DEVICE_PATH}"]`)).toHaveAttribute("aria-selected", "true");
  await expect(name).toHaveValue("Local changes");
  page.once("dialog", dialog => dialog.dismiss());
  await page.locator(".properties-editor-toolbar").getByRole("button", { name: "Refresh" }).click();
  await expect(name).toHaveValue("Local changes");
  page.once("dialog", dialog => dialog.accept());
  await page.getByRole("button", { name: "Revert" }).click();
  await expect(drafts).toHaveCount(0);
  await expect(name).toHaveValue("Lab sensor");
});

test("keyboard selection and context menu keep a single tree tab stop", async ({ page }) => {
  const sensor = page.locator(`.tree-row[title="${MOCK_DEVICE_PATH}"]`);
  await sensor.focus();
  await sensor.press("Shift+F10");
  const menu = page.getByRole("menu");
  await expect(menu).toBeVisible();
  await expect(menu.locator("button:enabled").first()).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(sensor).toBeFocused();
  await sensor.press("ArrowUp");
  await expect(page.locator('.tree-row[tabindex="0"]')).toHaveCount(1);
  await expect(page.locator('.tree-row[title="root.platform.devices"]')).toBeFocused();
});

test("tree search reveals matches without changing collapsed folders", async ({ page }) => {
  const devices = page.locator('.tree-row[title="root.platform.devices"]');
  await devices.locator(".tree-toggle").click();
  await expect(devices).toHaveAttribute("aria-expanded", "false");
  await page.route("**/api/v1/objects/search?*", route => {
    const query = new URL(route.request().url()).searchParams.get("q");
    const objects = query === "lab" ? [
      { path: "root.platform", type: "PLATFORM", displayName: "Platform" },
      { path: "root.platform.devices", type: "DEVICES", displayName: "Devices" },
      { path: MOCK_DEVICE_PATH, type: "DEVICE", displayName: "Lab sensor" },
    ] : [];
    return route.fulfill({ json: { query, objects, matchCount: objects.length ? 1 : 0, truncated: false } });
  });
  const input = page.locator('.sidebar input[type="search"]');
  await input.fill("lab");
  await expect(page.locator(".tree-label", { hasText: "Lab sensor" })).toBeVisible();
  await input.fill("nonexistent");
  await expect(page.locator(".tree-empty")).toBeVisible();
  await input.press("Escape");
  await expect(devices).toHaveAttribute("aria-expanded", "false");
});
