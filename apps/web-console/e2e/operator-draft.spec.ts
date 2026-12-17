import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

const fab = readFileSync(
  resolve(process.cwd(), "../../packages/ispf-server/src/main/resources/static/ispf-embed/operator-agent-fab.js"),
  "utf8",
);

test.beforeEach(async ({ page }) => {
  await page.route("https://ui.test/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/apps/plant/") {
      return route.fulfill({
        contentType: "text/html",
        body: '<script>sessionStorage.setItem("ispf-auth-session", JSON.stringify({token:"fixture"}))</script><script src="/operator-agent-fab.js" data-app-id="plant" defer></script>',
      });
    }
    if (path.endsWith(".js")) return route.fulfill({ contentType: "application/javascript", body: fab });
    if (path.endsWith(".css")) return route.fulfill({ contentType: "text/css", body: "" });
    if (path.endsWith("/status")) return route.fulfill({ json: { title: "Test" } });
    if (path.endsWith("/sessions")) return route.fulfill({ json: { sessionId: "test" } });
    if (path.endsWith("/test/messages")) {
      return route.fulfill({ json: { summary: "Reply " + route.request().postDataJSON().message } });
    }
    return route.abort();
  });
  await page.goto("https://ui.test/apps/plant/");
});

test("normal chat has no draft control and renders plain answers", async ({ page }) => {
  await page.locator(".ispf-op-agent-fab").click();
  await expect(page.locator("[data-draft]")).toHaveCount(0);
  await page.locator("textarea").fill("hello");
  await page.locator("button[type=submit]").click();
  await expect(page.locator(".ispf-op-agent-bubble.agent")).toHaveText("Reply hello");
});

test("host can preview a draft but review requires an explicit click", async ({ page }) => {
  await page.evaluate(() => {
    window.addEventListener("ispf:operator-draft", event => {
      const detail = (event as CustomEvent).detail;
      if (detail.appId !== "plant") return;
      detail.label = "Draft";
      detail.prepare = async (input: string, ask: (message: string) => Promise<string>) => ({
        text: await ask("Form " + input),
        reviewLabel: "Review",
        review: () => { document.body.dataset.reviewed = "yes"; },
      });
    });
  });
  await page.locator(".ispf-op-agent-fab").click();
  await page.locator("textarea").fill("<b>42</b>");
  await page.locator("[data-draft]").click();
  await expect(page.locator(".ispf-op-agent-bubble.agent")).toContainText("Reply Form <b>42</b>");
  await expect(page.locator(".ispf-op-agent-bubble b")).toHaveCount(0);
  await expect(page.locator("body")).not.toHaveAttribute("data-reviewed", "yes");
  await page.locator("[data-review]").click();
  await expect(page.locator("body")).toHaveAttribute("data-reviewed", "yes");
  await expect(page.locator(".ispf-op-agent-drawer")).toHaveCount(0);
});
