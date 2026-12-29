import { test, expect, type Page } from "@playwright/test";

export async function liveLoginField(page: Page) {
  const field = page.getByLabel("Username");
  if (process.env.E2E_REQUIRE_LOGIN === "true") {
    await expect(field).toBeVisible({ timeout: 30_000 });
  } else if (!(await field.isVisible().catch(() => false))) {
    test.skip(true, "Local login form not available (OIDC-only server)");
  }
  return field;
}
