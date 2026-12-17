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

test("deleting the selected object from the context menu returns to root", async ({ page }) => {
  await page.route("**/api/v1/objects/bulk-delete", route => {
    expect(route.request().postDataJSON().paths).toEqual([MOCK_DEVICE_PATH]);
    return route.fulfill({ json: { deleted: 1, results: [{ path: MOCK_DEVICE_PATH, success: true, error: null }] } });
  });
  await selectTreeObjectByLabel(page, "Lab sensor");
  await expect(page).toHaveURL(/path=root\.platform\.devices\./);
  await page.locator(`.tree-row[title="${MOCK_DEVICE_PATH}"]`).click({ button: "right" });
  page.once("dialog", dialog => dialog.accept());
  await page.getByRole("menu").getByText("Delete objects", { exact: true }).click();
  await expect(page).not.toHaveURL(/[?&]path=/);
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem("ispf-tree-selected-path"))).toBe("root");
});

test("unknown deep link resets only after a confirmed 404", async ({ page }) => {
  await page.route("**/api/v1/objects/by-path/editor?path=root.missing", route =>
    route.fulfill({ status: 404, json: { message: "Missing object" } }));
  const missing = page.waitForResponse(response => response.url().includes("editor?path=root.missing"));
  await page.goto("/?mode=admin&lang=en&path=root.missing");
  expect((await missing).status()).toBe(404);
  await expect(page).not.toHaveURL(/[?&]path=/, { timeout: 15000 });
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem("ispf-tree-selected-path"))).toBe("root");
});

test("refresh from the previous editor cannot discard a reopened draft", async ({ page }) => {
  await selectTreeObjectByLabel(page, "Lab sensor");
  const name = page.locator(".properties-editor").getByLabel("Display name", { exact: true }).first();
  await name.fill("Before refresh");
  const url = "**/api/v1/objects/by-path/editor?path=" + MOCK_DEVICE_PATH;
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route(url, async route => {
    await gate;
    await route.fallback();
  }, { times: 1 });
  const pending = page.waitForRequest(url);
  const completed = page.waitForResponse(url);
  page.once("dialog", dialog => dialog.accept());
  await page.locator(".properties-editor-toolbar").getByRole("button", { name: "Refresh" }).click();
  await pending;
  try {
    await selectTreeObjectByLabel(page, "Devices");
    await page.locator("#tree-drafts").selectOption(MOCK_DEVICE_PATH);
    await expect(name).toHaveValue("Before refresh");
    await name.fill("Newer edits");
  } finally {
    release();
  }
  await completed;
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
  await expect(name).toHaveValue("Newer edits");
  await expect(page.locator("#tree-drafts")).toBeVisible();
});
