import { chromium, expect } from "@playwright/test";

const port = Number(process.argv[2]);
if (!Number.isInteger(port) || port <= 0 || port > 65535) throw new Error("Missing candidate port");
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_EXECUTABLE });
try {
  const page = await browser.newPage({ locale: "en-US" });
  const origin = `http://127.0.0.1:${port}`;
  await page.goto(origin);
  await expect(page.getByLabel("Username")).toBeVisible({ timeout: 30000 });
  if (new URL(page.url()).origin !== origin) throw new Error("Unexpected login redirect");
  await page.getByLabel("Username").fill("admin");
  await page.getByLabel("Password").fill("admin");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByTestId("admin-shell")).toBeVisible({ timeout: 30000 });
} finally {
  await browser.close();
}
