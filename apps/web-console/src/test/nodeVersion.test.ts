import { readFileSync } from "node:fs";
import { expect, test } from "vitest";

test("the documented runtime and lockfile agree with the DOM test environment", () => {
  const manifest = JSON.parse(readFileSync(new URL("../../package.json", import.meta.url), "utf8"));
  const lock = JSON.parse(readFileSync(new URL("../../package-lock.json", import.meta.url), "utf8"));
  const minimum = readFileSync(new URL("../../.nvmrc", import.meta.url), "utf8").trim();
  const supported = lock.packages["node_modules/jsdom"].engines.node;
  expect(manifest.engines.node).toBe(supported);
  expect(lock.packages[""].engines.node).toBe(supported);
  expect(supported.split(" || ")[0]).toBe("^" + minimum);
});
