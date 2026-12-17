import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

test.beforeEach(async ({ page }) => {
  const diagramJson = JSON.stringify({
    width: 600, height: 360,
    elements: [40, 183].map((x, i) => ({
      id: "tank" + i, symbolId: "tank.vertical", x, y: 80, bindings: {}, props: {},
    })),
  });
  await mockAuthenticatedApi(page, { dashboardLayout: { widgets: [
    { id: "w1", type: "label", title: "KPI", text: "42", x: 0, y: 0, w: 24, h: 12 },
    { id: "panel", type: "panel", title: "Area", x: 0, y: 25, w: 60, h: 20,
      childrenJson: JSON.stringify(["a", "b"].map(id => ({
        id, type: "label", title: "Sensor " + id, text: id, x: 0, y: 0, w: 30, h: 8,
      }))) },
    { id: "w2", type: "scada-mimic", title: "Plant", diagramJson, x: 32, y: 0, w: 44, h: 23 },
  ] } });
  await seedAuthSession(page);
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Dashboards");
  await selectTreeObjectByLabel(page, "Ops board");
  await page.locator(".dashboard-toolbar").getByRole("button", { name: "Editor", exact: true }).click();
});

test("grid visibility, selection, one-step undo and draft preview", async ({ page }) => {
  const tools = page.locator(".dashboard-canvas-controls");
  const grid = page.locator(".dashboard-canvas--editor > .dashboard-grid-host");
  const toggle = tools.getByRole("button", { name: /Grid/ });
  await expect(toggle).toHaveAttribute("aria-pressed", "true");
  await toggle.click();
  await expect(grid.locator(".dashboard-grid-canvas").first()).toHaveCSS("background-image", "none");
  const item = grid.locator(".dashboard-grid-item").first();
  const box = await item.boundingBox();
  if (!box) throw new Error("Missing widget");
  await page.mouse.move(box.x + 12, box.y + 12);
  await page.mouse.down();
  await page.mouse.move(box.x + 12, box.y + 60, { steps: 3 });
  await expect(tools).toContainText("Y 4");
  await page.keyboard.press("Control+z");
  await expect(tools).toContainText("Y 4");
  // Deliver both moves before React can commit the intermediate layout.
  await page.evaluate(({ x, y }) => {
    for (const dy of [84, 60]) document.dispatchEvent(new MouseEvent("mousemove", {
      bubbles: true, clientX: x + 12, clientY: y + dy, buttons: 1,
    }));
  }, box);
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
  await expect(tools).toContainText("Y 4");
  await page.mouse.move(box.x + 12, box.y + 108, { steps: 3 });
  await page.mouse.up();
  await expect(tools).toContainText("Y 8");
  await toggle.click();
  await expect(grid.locator(".dashboard-grid-canvas").first()).toHaveCSS("background-image", /radial-gradient/);
  await expect(page.locator(".admin-copilot-fab")).toBeHidden();
  const toolbar = page.locator(".dashboard-toolbar");
  await expect(toolbar).toContainText("Unsaved changes");
  await toolbar.getByRole("button", { name: "Undo" }).click();
  await expect(tools).toContainText("Y 0");
  await toolbar.getByRole("button", { name: "Redo" }).click();
  await expect(tools).toContainText("Y 8");
  await page.keyboard.press("Escape");
  await expect(grid.locator(".selected")).toHaveCount(0);
  await toolbar.getByRole("button", { name: "View", exact: true }).click();
  await toolbar.locator(".dashboard-preview-width").click();
  await page.getByText("390 px", { exact: true }).click();
  await expect(page.locator(".dashboard-canvas > .dashboard-grid-host")).toHaveCSS("width", "390px");
  await expect(toolbar).toContainText("Unsaved changes");
});

test("mimic editing keeps dashboard shortcuts isolated and preserves group offsets", async ({ page }) => {
  await page.locator(".dashboard-widget-picker").click();
  await page.getByText("Plant · w2", { exact: true }).click();
  await page.getByRole("button", { name: "Open mimic editor" }).click();
  const modal = page.getByTestId("scada-mimic-editor");
  await modal.getByRole("button", { name: "Show grid" }).click();
  await expect(modal.locator("pattern#scada-grid")).toHaveAttribute("width", "10");
  await modal.getByRole("button", { name: "Snap to grid" }).click();
  const a = modal.locator('[data-element-id="tank0"]');
  const b = modal.locator('[data-element-id="tank1"]');
  await a.click();
  await b.click({ modifiers: ["Shift"] });
  await expect(modal).toHaveAttribute("data-selected-count", "2");
  await expect(modal.getByText(/Move or align the group/)).toBeVisible();
  await expect(modal.getByText(/Select an element or connection/)).toHaveCount(0);
  const position = (element: typeof a) => element.evaluate(node => (node as SVGGraphicsElement).transform.baseVal.getItem(0).matrix.e);
  const x = await position(a);
  const distance = (await position(b)) - x;
  const box = await a.boundingBox();
  if (!box) throw new Error("Missing element");
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width / 2 + 22, box.y + box.height / 2, { steps: 3 });
  await expect.poll(() => position(a)).not.toBe(x);
  const midDrag = await position(a);
  await page.keyboard.press("Control+z");
  expect(await position(a)).toBe(midDrag);
  await page.mouse.move(box.x + box.width / 2 + 44, box.y + box.height / 2, { steps: 3 });
  await page.mouse.up();
  expect(await position(a)).not.toBe(x);
  expect((await position(b)) - (await position(a))).toBeCloseTo(distance);
  // A click without movement must end the gesture and release the undo guard.
  await a.click();
  await page.keyboard.press("Control+z");
  await expect.poll(() => position(a)).toBe(x);
  await page.keyboard.press("Delete");
  await expect(a).toHaveCount(0);
  await expect(modal).toBeVisible();
  await page.keyboard.press("Control+z");
  await expect(a).toBeVisible();
  await modal.getByRole("button", { name: "Close", exact: true }).click();
  await expect(page.locator(".dashboard-grid-item.selected")).toHaveCount(1);
});

test("raise a covered child without changing the root layers", async ({ page }) => {
  await page.locator(".dashboard-widget-picker").click();
  await page.getByText("Area / Sensor a · a", { exact: true }).click();
  await page.getByRole("button", { name: "To front", exact: true }).click();
  await page.keyboard.press("Escape");
  const items = page.locator(".dashboard-grid-host--nested .dashboard-grid-item");
  await expect(items).toHaveCount(2);
  const layer = (title: string) => items.filter({ hasText: title }).evaluate(n => Number(getComputedStyle(n).zIndex));
  expect(await layer("Sensor a")).toBeGreaterThan(await layer("Sensor b"));
  await expect(page.locator(".dashboard-canvas--editor > .dashboard-grid-host > .dashboard-grid-canvas > .dashboard-grid-item")).toHaveCount(3);
});
