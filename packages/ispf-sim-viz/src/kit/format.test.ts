import { describe, expect, it } from "vitest";
import { changedParams, minimalSufficient, validateImportRows } from "./format";

describe("sim kit formatters", () => {
  it("lists parameters that differ from base", () => {
    const specs = [
      { name: "cranes", group: "plant", label: "Cranes", default: 4 },
      { name: "seed", group: "run", label: "Seed", default: 1 },
    ];
    expect(changedParams(specs, { cranes: 6, seed: 1 }, { cranes: 4, seed: 1 })).toEqual(["cranes"]);
  });

  it("validates required numbers and ranges", () => {
    const issues = validateImportRows(
      [{ qty: "", name: "a" }, { qty: "12", name: "b" }, { qty: "-1", name: "c" }],
      [{ column: "qty", type: "number", required: true, min: 0 }],
    );
    expect(issues.map((issue) => issue.message)).toEqual(["required", "below min"]);
  });

  it("picks the smallest sufficient trial", () => {
    const best = minimalSufficient([
      { id: "a", meetsTarget: true, score: 8 },
      { id: "b", meetsTarget: true, score: 5 },
      { id: "c", meetsTarget: false, score: 3 },
    ]);
    expect(best?.id).toBe("b");
  });
});
