import { expect, it } from "vitest";
import type { VariableDto } from "../../types";
import { comparisonSignals } from "./variableHistoryFields";

it("includes fallback signals but excludes record snapshots and unreadable variables", () => {
  const variable = { name: "speed", historyEnabled: true } as VariableDto;
  expect(comparisonSignals([variable, { ...variable, readable: false }]))
    .toEqual([{ variable: "speed", field: "value" }]);
});
