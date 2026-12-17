import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

test("load a model, open flow and rotate the completed run", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const document = { format: "sim-model-v1", flow: [
    { id: "in", block: "Source", next: "out" }, { id: "out", block: "Sink" },
  ] };
  await page.route("**/sim/models/by-path?*", route => route.fulfill({ json: { document } }));
  await page.route("**/sim/experiments", route => route.fulfill({ json: { runId: "test-run" } }));
  await page.route("**/sim/runs/test-run/control", route => route.fulfill({ json: {} }));
  await page.route("**/sim/runs/test-run", route => route.fulfill({ json: {
    status: "COMPLETED", entityStats: { poseTrace: [
      { t: 1, entityId: 1, type: "Wagon", x: 2, y: 3 }, { t: 1, entityId: 2, x: 6, y: 8 },
    ] },
  } }));
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Sim models");
  await selectTreeObjectByLabel(page, "Assembly line");
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  await button("Editor").click();
  await button("Flow").click();
  await expect(page.getByRole("combobox", { name: "Palette" })).toBeVisible();
  await button("Run (job)").click();
  await expect(page.getByText(/Queued COMPLETED/)).toBeVisible();
  const scene = page.locator('canvas[aria-label="Perspective"]');
  const before = await scene.screenshot();
  await page.getByRole("slider", { name: /Perspective/ }).press("Home");
  await expect.poll(async () => (await scene.screenshot()).equals(before)).toBe(false);
});
