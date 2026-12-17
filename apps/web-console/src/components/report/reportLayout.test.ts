import { expect, it } from "vitest";
import { changeSummary, readLayout, validRule, type Rule } from "./reportLayout";

const rule: Rule = { group: "site", field: "power", operation: "avg", decimals: 3, label: "kW", totalLabel: "All" };
it("retains other layout settings when enabling or removing the summary", () => {
  const base = { heading: { color: "red" } };
  const enabled = changeSummary(base, rule);
  expect(readLayout(enabled)?.rule).toEqual(rule);
  expect(JSON.parse(changeSummary(JSON.parse(enabled)))).toEqual(base);
  for (const old of ["legacy", "null", "[]", '{"ispfSummaryV1":{"operation":"future"}}']) expect(readLayout(old)).toBeNull();
});
it("requires both grouping and metric fields until the rule changes", () => {
  const columns = [{ field: "site", label: "Location" }];
  expect(validRule(rule, columns)).toBe(false);
  expect(validRule({ ...rule, operation: "count" }, columns)).toBe(true);
  expect(validRule({ ...rule, operation: "count" }, [])).toBe(false);
  expect(validRule(rule, [...columns, { field: "power", label: "Power" }])).toBe(true);
});
