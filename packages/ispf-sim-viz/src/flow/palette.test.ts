import { describe, expect, it } from "vitest";
import { fromSimModel } from "./fromSimModel";
import { BLOCK_PALETTE, isKnownBlockType, nextBlockId } from "./palette";
import { flowStructuralDiff, isEmptyStructuralDiff } from "./structuralDiff";
import { extractFlowStructure, toSimModel } from "./toSimModel";

describe("flow palette", () => {
  it("lists known block types including MoveTo", () => {
    expect(isKnownBlockType("Source")).toBe(true);
    expect(isKnownBlockType("MoveTo")).toBe(true);
    expect(isKnownBlockType("NotABlock")).toBe(false);
    expect(BLOCK_PALETTE.length).toBeGreaterThan(10);
  });

  it("allocates unique ids", () => {
    expect(nextBlockId("Delay", ["Delay", "Delay_2"])).toBe("Delay_3");
  });

  it("adding a palette node keeps prior flow structure intact for existing ids", () => {
    const doc = {
      format: "sim-model-v1",
      id: "palette-rt",
      flow: [
        { id: "src", block: "Source", next: "sink" },
        { id: "sink", block: "Sink" },
      ],
    };
    const diagram = fromSimModel(doc);
    const id = nextBlockId("Delay", diagram.nodes.map((n) => n.id));
    diagram.nodes.push({
      id,
      blockType: "Delay",
      x: 200,
      y: 40,
      raw: { id, block: "Delay", delay: 1 },
    });
    const back = toSimModel(diagram, doc);
    const prior = extractFlowStructure(doc);
    const next = extractFlowStructure(back).filter((b) => b.id === "src" || b.id === "sink");
    const diff = flowStructuralDiff(prior, next);
    expect(isEmptyStructuralDiff(diff)).toBe(true);
    expect(back.flow.some((b) => b.id === id && b.block === "Delay")).toBe(true);
  });
});
