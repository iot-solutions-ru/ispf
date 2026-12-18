import { describe, it, expect } from "vitest";
import {
  fromRecipe,
  currentRecipe,
  decisionInputs,
  scenarioName,
  checkDocument,
  proposal,
  recipeShape,
  sdShape,
  modelPrompt,
} from "./studioModel";
describe("AI Studio model drafts", () => {
  it("builds a shared queue and separate scenario parameters", () => {
    const spec = JSON.parse(recipeShape);
    spec.flows.push({ ...spec.flows[0], name: "New orders" });
    const d = fromRecipe(spec, "test", "Base");
    expect(
      d.flow.filter((x) => x.block === "Seize").map((x) => x.seize),
    ).toEqual([["res0"], ["res0"]]);
    expect(d.scenarios.map((x) => x.params.slots0)).toEqual([2, 1]);
    expect(d.flow[0].arrivals).toHaveLength(20);
  });
  it("rejects unknown resources, invalid capacities and late arrivals", () => {
    const spec = JSON.parse(recipeShape);
    for (const steps of [["missing"], []])
      expect(() =>
        fromRecipe(
          { ...spec, flows: [{ ...spec.flows[0], steps }] },
          "test",
          "Base",
        ),
      ).toThrow();
    spec.flows[0].start = 480;
    expect(() => fromRecipe(spec, "test", "Base")).toThrow();
    spec.flows[0].start = 0;
    spec.resources[0].slots = 0;
    expect(() => fromRecipe(spec, "test", "Base")).toThrow();
  });
  it("creates an isolated SD copy without bindings or scripts", () => {
    const doc = JSON.parse(sdShape);
    expect(checkDocument(doc, "copy").id).toBe("copy");
    for (const fields of [
      { writeBack: {} },
      { bindings: [{}] },
      { flow: [{ block: "Custom" }] },
    ])
      expect(() => checkDocument({ ...doc, ...fields }, "new")).toThrow();
  });
  it("pins a proposal to the published application, site and revision", () => {
    const ctx = { site: "A", base: "v", reviewPath: "/apps/test/" };
    const out = proposal(ctx, { changes: [], site: "B", base: "bad" });
    expect(JSON.parse(out.text)).toMatchObject({ site: "A", base: "v" });
    expect(out.href).toMatch(/^\/apps\/test\//);
    expect(() =>
      proposal({ ...ctx, reviewPath: "//example.org" }, { changes: [] }),
    ).toThrow();
    expect(proposal(ctx, { changes: ["a".repeat(9000)] }).href).toBeNull();
  });
  it("asks the configured agent for a draft and retains user edits", () => {
    expect(modelPrompt("flow", "revise", { hours: 12 })).toContain(
      '"hours":12',
    );
  });
});
import { variants, parameterSet } from "./studioModel";
it("keeps locked parameters, original defaults and seed when comparing variants", () => {
  const model = {
    inputs: { rules: { fixed: ["fixed"] } },
    parameters: ["fixed", "free"].map((name) => ({
      name,
      type: "int",
      default: 2,
      min: 1,
      max: 4,
    })),
    scenarios: [{ seed: 7, params: { free: 3, fixed: 2 } }],
  };
  expect(parameterSet(model).fields.map((f) => f.name)).toEqual(["free"]);
  const [base, other] = variants(
    model,
    { cases: [{ name: "more", params: { free: 4 } }] },
    "baseline",
  );
  expect(base.params.free).toBe(3);
  expect(other.params).toEqual({ fixed: 2, free: 4 });
  expect(other.seed).toBe(7);
  for (const params of [
    { free: 1.5 },
    { free: 6 },
    { fixed: 1 },
    { unknown: 3 },
  ])
    expect(() =>
      variants(model, { cases: [{ name: "invalid", params }] }, "base"),
    ).toThrow();
});

it("keeps edits that cannot be represented by the embedded recipe", () => {
  const doc = fromRecipe(JSON.parse(recipeShape), "test", "Base");
  expect(currentRecipe(doc)).toEqual(doc.inputs.studioRecipe);
  expect(currentRecipe({ ...doc, flow: [] })).toBeUndefined();
  expect(currentRecipe({ ...doc, scenarios: doc.scenarios.slice(1) })).toBeUndefined();
});

it("accepts id-only scenarios and numeric maps with optional bounds", () => {
  const doc = { format: "sim-model-v1", flow: [{ block: "Sink" }], scenarios: [{ id: "base" }],
    parameters: { free: 2, bounded: { default: 3, range: [1, 4] }, capped: { default: 2, max: 5 } } };
  expect(scenarioName(doc.scenarios[0])).toBe("base");
  expect(checkDocument(doc, "test")).toBeTruthy();
  expect(parameterSet(doc).seed).toBe(1);
  const cases = (params: Record<string, number>) =>
    variants(doc, { cases: [{ name: "test", params }] }, "base");
  expect(cases({ free: -10, capped: -3, bounded: 4 })[1].seed).toBe(1);
  expect(() => cases({ bounded: 5 })).toThrow();
  expect(() => cases({ capped: 6 })).toThrow();
});

it("groups by resolved inputs and offers only available derived goals", () => {
  const params = { horizon_h: 1, ssz_t: 20 };
  const flow = [{ id: "ships", arrivals: [{ t: 59 }] }];
  const run = { params_json: "{}", input_snapshot_json: JSON.stringify({ params, document: { flow } }),
    kpi_json: '{"count":1,"label":"text"}', entity_stats_json: '{"entities":[]}' };
  expect(decisionInputs(run)?.params).toEqual(params);
  expect(decisionInputs(run)?.metrics).toEqual(new Set(["count","port.tons","port.plan","port.ships","port.wagons","port.trucks"]));
  expect(decisionInputs({ ...run, entity_stats_json: null })?.metrics).toEqual(new Set(["count"]));
  expect(decisionInputs({ params_json: "{}" })).toBeUndefined();
});
