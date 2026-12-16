import { describe, expect, it } from "vitest";
import { fromSimModel } from "./fromSimModel.ts";
import { extractFlowStructure, toSimModel } from "./toSimModel.ts";
import { flowStructuralDiff, isEmptyStructuralDiff } from "./structuralDiff.ts";

describe("sim-model flow diagram round-trip", () => {
  it("preserves flow ids, blocks, and next links", () => {
    const doc = {
      format: "sim-model-v1",
      id: "rt-test",
      flow: [
        { id: "src", block: "Source", next: "q1" },
        { id: "q1", block: "Queue", next: "sink" },
        { id: "sink", block: "Sink" },
      ],
      diagramJson: { nodes: { src: { x: 10, y: 20 } } },
    };
    const diagram = fromSimModel(doc);
    const back = toSimModel(diagram, doc);
    const diff = flowStructuralDiff(extractFlowStructure(doc), extractFlowStructure(back));
    expect(isEmptyStructuralDiff(diff)).toBe(true);
    expect(back.diagramJson?.nodes?.src).toEqual({ x: 10, y: 20 });
  });
});