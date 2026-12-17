import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, MOCK_DEVICE_EDITOR, MOCK_DEVICE_PATH, MOCK_E2E_OPERATOR_UI, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

test("compare hourly signals, inspect raw quality and export the selected calendar day", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const variables = ["temperature", "pressure"].map(name => ({
    ...MOCK_DEVICE_EDITOR.variables[0], name, historyEnabled: true,
  }));
  const object = { ...MOCK_DEVICE_EDITOR.object, variableNames: variables.map(v => v.name) };
  await page.route("**/by-path/editor?*", route => new URL(route.request().url()).searchParams.get("path") === MOCK_DEVICE_PATH
    ? route.fulfill({ json: { ...MOCK_DEVICE_EDITOR, object, variables } }) : route.fallback());
  await page.route("**/by-path/variables?*", route => route.fulfill({ json: variables }));
  const times = [0, 1, 3, 4].map(hour => new Date(Date.UTC(2026, 8, 1, hour)).toISOString());
  await page.route("**/variables/history/aggregate?*", route => {
    const name = new URL(route.request().url()).searchParams.get("name");
    const buckets = times.map((ts, i) => {
      const avg = (name === "pressure" ? 30 : 20) + i;
      return { ts, avg, min: avg, max: avg, count: 2 };
    });
    return route.fulfill({ json: { buckets } });
  });
  await page.route("**/variables/history?*", route => route.fulfill({ json: {
    samples: times.map((ts, i) => ({ ts, value: 20 + i, quality: ["GOOD", "BAD", "UNCERTAIN", "GOOD"][i] })),
  } }));
  await page.route("**/variables/history/export?*", route => route.fulfill({ contentType: "text/csv", body: "ts,value" }));
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Devices");
  await selectTreeObjectByLabel(page, "Lab sensor");
  await page.getByRole("button", { name: "Variables", exact: true }).click();
  await page.locator(".property-history-chart-row button").first().click();
  const panel = page.locator(".variable-history-panel");
  await expect(panel.getByText("Gaps 1")).toBeVisible();
  await panel.locator(".history-compare").click();
  await page.getByText("pressure · value", { exact: true }).last().click();
  await expect(panel.locator(".recharts-line-curve")).toHaveCount(2);
  await expect(panel.getByText("Export includes only temperature · value")).toBeVisible();
  await panel.getByText("Gaps 1").click();
  await expect(page.locator(".ant-select-dropdown:visible")).toHaveCount(0);
  await panel.getByText("Raw samples").click();
  await expect(panel.getByText("Bad quality 1")).toBeVisible();
  await expect(panel.getByText("Uncertain 1")).toBeVisible();
  await panel.getByText("Yesterday").click();
  const request = page.waitForRequest("**/variables/history/export?*");
  await panel.getByRole("button", { name: "CSV" }).click();
  const params = new URL((await request).url()).searchParams;
  expect(params.get("calendarRange")).toBe("yesterday");
  expect(params.get("timeZone")).toBeTruthy();
  expect(params.has("from")).toBe(false);
  expect(params.has("to")).toBe(false);
});

test("cancel a batch, lock pending actions and retain failed alarms", async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  const ui = MOCK_E2E_OPERATOR_UI;
  const rule = { ...ui.alarmBar.rules[0], persistUntilDismiss: true, actions: { acknowledgeFunction: "ack" } };
  await page.route("**/operator-apps/e2e-operator/ui*", route => route.fulfill({ json: {
    ...ui, alarmBar: { ...ui.alarmBar, rules: [rule] },
  } }));
  await page.route("**/api/v1/events?*", route => route.fulfill({ json: [1, 2].map(id => ({
    id: String(id), eventName: "high-temp", objectPath: MOCK_DEVICE_PATH + id, level: "WARNING",
    timestamp: new Date().toISOString(), payload: { schema: {}, rows: [] },
  })) }));
  let calls = 0;
  let finish = () => {};
  const wait = new Promise<void>(resolve => { finish = resolve; });
  await page.route("**/functions/invoke-batch", async route => {
    calls++;
    const { items } = route.request().postDataJSON();
    await wait;
    await route.fulfill({ json: { results: items.map((item: object, i: number) => ({ ...item, ok: i === 0 })) } });
  });
  await page.goto("/?mode=operator&app=e2e-operator&lang=en");
  const bar = page.getByTestId("operator-alarm-bar");
  const batch = bar.getByTestId("operator-alarm-ack-all");
  await expect(batch).toContainText("(2)");
  page.once("dialog", dialog => dialog.dismiss());
  await batch.click();
  expect(calls).toBe(0);
  page.once("dialog", dialog => dialog.accept());
  await batch.click();
  await expect.poll(() => calls).toBe(1);
  const buttons = bar.getByRole("button", { name: "Acknowledge", exact: true });
  await expect(buttons.first()).toBeDisabled();
  finish();
  await expect(bar).toContainText("Acknowledgement failed (1)");
  await expect(buttons).toHaveCount(1);
  await expect(buttons).toBeEnabled();
  await expect(batch).toHaveCount(0);
});
