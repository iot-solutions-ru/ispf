import { describe, expect, it } from "vitest";
import {
  buildExperimentEnqueue,
  continuousBoundFromLevels,
  parseNumberMap,
} from "./experimentRequestBodies";

const base = {
  modelPath: "root.platform.sim-models.demo",
  baseParams: {} as Record<string, number>,
  baseSeed: 42,
  primaryKpi: "sojourn.mean",
  seedPolicy: "INDEPENDENT" as const,
  stopRule: "FIXED" as const,
  ciHalfWidth: 0.5,
  minReplications: 5,
  maxReplications: 20,
  useParallel: false,
  factorName: "craneCount",
  factorLevels: [2, 4, 8],
  repsPerLevel: 5,
  paramsA: {} as Record<string, number>,
  paramsB: { craneCount: 8 },
  optMethod: "GRID" as const,
  optSense: "MINIMIZE" as const,
};

describe("experimentRequestBodies", () => {
  it("builds monte-carlo body", () => {
    const plan = buildExperimentEnqueue({ ...base, kind: "monte-carlo" });
    expect(plan.path).toBe("/api/v1/sim/experiments/monte-carlo");
    expect(plan.body.primaryKpi).toBe("sojourn.mean");
    expect(plan.body.maxReplications).toBe(20);
  });

  it("builds sensitivity body", () => {
    const plan = buildExperimentEnqueue({ ...base, kind: "sensitivity" });
    expect(plan.path).toBe("/api/v1/sim/experiments/sensitivity");
    expect(plan.body.factors).toEqual([{ parameterName: "craneCount", levels: [2, 4, 8] }]);
  });

  it("builds crn-compare body", () => {
    const plan = buildExperimentEnqueue({ ...base, kind: "crn-compare" });
    expect(plan.path).toBe("/api/v1/sim/experiments/crn-compare");
    expect(plan.body.paramsB).toEqual({ craneCount: 8 });
  });

  it("builds optimizer GRID and continuous bounds with sorted min/max", () => {
    const grid = buildExperimentEnqueue({ ...base, kind: "optimizer", optMethod: "GRID" });
    expect(grid.path).toBe("/api/v1/sim/experiments/optimizer/plan");
    expect(grid.body.method).toBe("GRID");
    expect(grid.body.factors).toEqual([{ parameterName: "craneCount", levels: [2, 4, 8] }]);

    const ga = buildExperimentEnqueue({
      ...base,
      kind: "optimizer",
      optMethod: "GA",
      factorLevels: [8, 2],
    });
    expect(ga.body.method).toBe("GA");
    expect(ga.body.continuousBounds).toEqual([{ parameterName: "craneCount", min: 2, max: 8 }]);
    expect(continuousBoundFromLevels("x", [8, 2])).toEqual({ parameterName: "x", min: 2, max: 8 });
  });

  it("rejects empty GRID levels, blank factor names, and non-numeric params", () => {
    expect(() =>
      buildExperimentEnqueue({ ...base, kind: "optimizer", optMethod: "GRID", factorLevels: [] }),
    ).toThrow(/levels required/);
    expect(() =>
      buildExperimentEnqueue({ ...base, kind: "optimizer", optMethod: "GA", factorName: "  " }),
    ).toThrow(/factor name required/);
    expect(parseNumberMap('{"craneCount":8}')).toEqual({ craneCount: 8 });
    expect(parseNumberMap('{"craneCount":"8"}')).toEqual({ craneCount: 8 });
    expect(() => parseNumberMap('{"craneCount":"x"}')).toThrow(/finite number/);
  });
});
