import { test, expect } from "@playwright/test";
import { mockAuthenticatedApi, seedAuthSession } from "./fixtures/apiMocks";

test.beforeEach(async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  await page.route("**/api/v1/applications/*/deploy/history", route => route.fulfill({ json: [] }));
});

const studio = "/?mode=admin&lang=en&workspace=ai-studio";

test("a starter edits the draft and keeps it across studio tabs", async ({ page }) => {
  await page.goto(studio);
  const input = page.getByRole("textbox", { name: "Message to agent…" });
  const prevented = await input.evaluate(element => {
    const paste = (image: boolean) => {
      const data = new DataTransfer();
      data.setData("text/plain", "paste");
      if (image) data.items.add(new File(["image"], "shot.png", { type: "image/png" }));
      const event = new ClipboardEvent("paste", { bubbles: true, cancelable: true, clipboardData: data });
      element.dispatchEvent(event);
      return event.defaultPrevented;
    };
    return [paste(true), paste(false)];
  });
  expect(prevented).toEqual([true, false]);
  await input.fill("Draft");
  await page.getByRole("button", { name: "What devices and dashboards are on the platform?" }).click();
  await expect(input).toHaveValue("Draft\nWhat devices and dashboards are on the platform?");
  await expect(page.locator(".ai-agent-chat-compose button[type=submit]")).toBeDisabled();
  await page.locator(".ai-agent-chat").getByRole("button", { name: "Status" }).click();
  await expect(page.getByRole("tab", { name: "Status" })).toHaveAttribute("aria-selected", "true");
  await page.getByRole("tab", { name: "Agent", exact: true }).click();
  await expect(input).toHaveValue("Draft\nWhat devices and dashboards are on the platform?");
});

test("validation belongs to the current manifest and publishing requires confirmation", async ({ page }) => {
  await page.route("**/api/v1/ai/tools/validate-bundle", route => route.fulfill({ json: { valid: true } }));
  await page.goto(studio);
  await page.getByRole("tab", { name: "App package" }).click();
  const file = page.getByTestId("bundle-manifest-file");
  const editor = page.locator("#studio-manifest");
  const original = await editor.inputValue();
  await file.setInputFiles({ name: "bad.json", mimeType: "application/json", buffer: Buffer.from("[]") });
  await expect(page.getByText("Expected a JSON object.", { exact: true })).toBeVisible();
  await expect(editor).toHaveValue(original);
  await expect(page.getByRole("button", { name: "Publish", exact: true })).toBeDisabled();
  await file.setInputFiles({ name: "demo.json", mimeType: "application/json", buffer: Buffer.from('{"version":"2"}') });
  await expect(editor).toHaveValue(/"version": "2"/);
  await page.getByRole("button", { name: "Validate", exact: true }).click();
  await expect(page.getByLabel("Validation result")).toHaveValue(/"valid": true/);
  await editor.fill('{"version":"3"}');
  await expect(page.getByLabel("Validation result")).toHaveCount(0);
  await page.getByRole("button", { name: "Publish", exact: true }).click();
  await expect(page.getByText("Publish ai-generated?")).toBeVisible();
  await page.getByRole("button", { name: "Cancel", exact: true }).click();
  await page.getByRole("tab", { name: "Preferences" }).click();
  await page.getByRole("checkbox", { name: "Restore last chat when opening console" }).uncheck();
  await page.getByRole("tab", { name: "App package" }).click();
  await expect(editor).toHaveValue('{"version":"3"}');
});

test("compact studio keeps navigation, editor and launchers separate on resize", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("ispf-theme", "dark"));
  await page.goto("/?mode=admin&lang=ru&workspace=ai-studio");
  const composer = page.locator(".ai-agent-chat-compose");
  await expect(composer).toBeVisible();
  for (const width of [1280, 390, 360]) {
    await page.setViewportSize({ width, height: 800 });
    if (width <= 390) {
      await expect(page.locator(".ai-studio-tabs > .ant-tabs-nav .ant-tabs-nav-operations")).toBeHidden();
    }
    await expect(composer).toBeInViewport({ ratio: 1 });
    await expect.poll(async () => {
      const field = await composer.boundingBox();
      const tutor = await page.locator(".first-run-tutor-chip").boundingBox();
      return field && tutor && field.y + field.height <= tutor.y;
    }).toBe(true);
    for (const name of ["Модели", "Пакет приложения", "Статус", "Настройки", "Агент"]) {
      const tab = page.getByRole("tab", { name, exact: true });
      await expect(tab).toBeInViewport({ ratio: 1 });
      await tab.click();
      const panel = page.getByRole("tabpanel", { name });
      await expect(panel).toBeVisible();
      await expect.poll(() => panel.evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
    }
  }
});

test("tools can be filtered and clearing local sessions can be cancelled", async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem("ispf-agent-chats", JSON.stringify({
      activeSessionId: null, chats: [{ id: "demo", title: "Test session", updatedAt: "2026-01-01T00:00:00Z" }],
    }));
    localStorage.setItem("ispf-ai-studio-prefs", JSON.stringify({ restoreLastChat: false }));
  });
  await page.route("**/api/v1/ai/agent/tools", route => route.fulfill({ json: { tools: [
    { name: "read_history", description: "Retrieve observations" },
    { name: "list_devices", description: "Show devices" },
  ] } }));
  await page.goto(studio);
  await page.getByRole("tab", { name: "Status" }).click();
  await page.getByRole("searchbox").fill("devices");
  await expect(page.getByText("list_devices", { exact: true })).toBeVisible();
  await expect(page.getByText("read_history", { exact: true })).toHaveCount(0);
  await page.getByRole("tab", { name: "Preferences" }).click();
  const clear = page.locator(".ai-studio-prefs-card--danger-zone button");
  await clear.click();
  await page.getByRole("button", { name: "Cancel", exact: true }).click();
  await expect(clear).toBeEnabled();
  await clear.click();
  await page.getByRole("button", { name: "OK", exact: true }).click();
  await expect(clear).toBeDisabled();
});

test("generation hint waits for the provider response", async ({ page }) => {
  let release!: () => void;
  const ready = new Promise<void>(resolve => { release = resolve; });
  await page.route("**/api/v1/ai/provider", async route => {
    await ready;
    await route.fulfill({ json: { available: false, providerId: "none" } });
  });
  await page.goto(studio);
  await page.getByRole("tab", { name: "App package" }).click();
  await expect(page.locator("#studio-manifest")).toBeVisible();
  const hint = page.getByText("Generation requires a language model.", { exact: false });
  await expect(hint).toHaveCount(0);
  release();
  await expect(hint).toBeVisible();
});
