import { expect, test } from "@playwright/test";
import { mockAuthenticatedApi, seedAuthSession } from "./fixtures/apiMocks";

test("a conflicting preview cannot be reused for another change set", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const items = ["First", "Second"].map(id => ({
    id, title: id, author: "demo", status: "DRAFT",
    updatedAt: "2026-01-01T10:00:00Z",
    ops: [{ op: "UPDATE_INFO", path: "root.platform", expectedRevision: 1 }],
  }));
  const applied: string[] = [];
  await page.route("**/api/v1/platform/change-sets**", route => {
    const url = new URL(route.request().url());
    const path = url.pathname;
    if (path.endsWith("/apply")) {
      applied.push(path + url.search);
      return route.fulfill({ json: { status: "APPLIED", applied: [], count: 0 } });
    }
    if (path.endsWith("/preview")) {
      const item = items.find(row => path.endsWith("/" + row.id + "/preview"))!;
      const conflicts = item.id === "First" ? [{ ...item.ops[0], currentRevision: 2 }] : [];
      return route.fulfill({ json: {
        changeSetId: item.id, title: item.title, conflicts, conflictCount: conflicts.length, applicable: [],
      } });
    }
    return route.fulfill({ json: items.find(row => path.endsWith("/" + row.id)) ?? items });
  });

  await page.goto("/?mode=admin&lang=en&workspace=system&section=changeSets");
  const panel = page.locator(".platform-change-sets-panel");
  const preview = panel.getByRole("button", { name: "Preview", exact: true });
  const force = panel.getByRole("button", { name: /Force apply/ });
  await panel.getByRole("button", { name: "First" }).click();
  await preview.click();
  await force.click();
  await expect(page.locator(".ant-popconfirm")).toBeVisible();
  expect(applied).toEqual([]);
  await page.keyboard.press("Escape");
  await panel.getByRole("button", { name: "Second" }).click();
  await expect(panel.getByRole("heading", { name: "Second" })).toBeVisible();
  await expect(force).toHaveCount(0);
  const apply = panel.getByRole("button", { name: "Apply", exact: true });
  await expect(apply).toHaveCount(0);
  await preview.click();
  await apply.click();
  await page.locator(".ant-popconfirm:visible").getByRole("button", { name: "Apply" }).click();
  await expect.poll(() => applied).toEqual(["/api/v1/platform/change-sets/Second/apply"]);
  await panel.getByRole("button", { name: "First" }).click();
  await preview.click();
  await force.click();
  await page.locator(".ant-popconfirm:visible").getByRole("button", { name: "Apply" }).click();
  await expect.poll(() => applied).toEqual([
    "/api/v1/platform/change-sets/Second/apply",
    "/api/v1/platform/change-sets/First/apply?force=true",
  ]);
  await panel.getByRole("button", { name: "First" }).click();
  await expect(panel.getByText("Change set applied", { exact: true })).toBeVisible();
  await expect(preview).toBeDisabled();
  await expect(preview).toHaveAttribute("aria-busy", "false");
});
