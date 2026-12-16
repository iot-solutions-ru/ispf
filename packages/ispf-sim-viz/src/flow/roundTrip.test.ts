import { describe, expect, it } from "vitest";
import { fromSimModel } from "./fromSimModel";
import { extractFlowStructure, toSimModel } from "./toSimModel";
import { flowStructuralDiff, isEmptyStructuralDiff } from "./structuralDiff";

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

  it("preserves non-string next on layout-only drag", () => {
    const branching = ["a", "b"];
    const doc = {
      format: "sim-model-v1",
      id: "branch-test",
      flow: [
        { id: "src", block: "Source", next: branching },
        { id: "a", block: "Sink" },
        { id: "b", block: "Sink" },
      ],
      diagramJson: { nodes: { src: { x: 1, y: 2 } } },
    };
    const diagram = fromSimModel(doc);
    expect(diagram.edges.map((e) => e.target).sort()).toEqual(["a", "b"]);
    const moved = {
      ...diagram,
      nodes: diagram.nodes.map((n) => (n.id === "src" ? { ...n, x: 99, y: 88 } : n)),
    };
    const back = toSimModel(moved, doc);
    expect(back.flow.find((b) => b.id === "src")?.next).toEqual(branching);
    expect(back.diagramJson?.nodes?.src).toEqual({ x: 99, y: 88 });
    const diff = flowStructuralDiff(extractFlowStructure(doc), extractFlowStructure(back));
    expect(isEmptyStructuralDiff(diff)).toBe(true);
  });

  it("skips dangling next and dedupes duplicate edge ids", () => {
    const doc = {
      format: "sim-model-v1",
      id: "edge-safety",
      flow: [
        { id: "src", block: "Source", next: ["a", "missing", "a"] },
        { id: "a", block: "Sink" },
      ],
    };
    const diagram = fromSimModel(doc);
    expect(diagram.edges).toEqual([{ id: "src->a", source: "src", target: "a" }]);
  });
});
