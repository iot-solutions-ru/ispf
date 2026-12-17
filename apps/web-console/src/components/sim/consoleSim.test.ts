import { describe, expect, it } from "vitest";
import { fromSimModel, nextBlockId, toSimModel } from "./modelLayout";
import { framesFromEntityStats, sceneBounds } from "./sceneData";

describe("console model layout", () => {
  it("preserves branch definitions, metadata and custom blocks on drag", () => {
    const doc = {
      flow: [{ id: "route-0", block: "SelectOutput", next: { yes: "b", no: ["c", "missing"] } },
        { id: "b", block: "Custom", args: [1, 2] }, { id: "c", block: "Sink" }],
      diagramJson: { nodes: { b: { x: 3, y: 4, color: "red" } }, viewport: { zoom: 2 } },
      bindings: [{ toParam: "speed" }],
    };
    const layout = fromSimModel(doc);
    expect(layout.edges.map(e => e.target).sort()).toEqual(["b", "c"]);
    expect(layout.edges.every(e => e.id !== "route-0")).toBe(true);
    layout.nodes[1].x = 90;
    const updated = toSimModel(layout, doc);
    expect(updated).toMatchObject({ flow: doc.flow, bindings: doc.bindings,
      diagramJson: { viewport: { zoom: 2 }, nodes: { b: { x: 90, y: 4, color: "red" } } } });
    expect(doc.diagramJson.nodes.b.x).toBe(3);
    expect(nextBlockId("Delay", ["Delay1", "Delay3"])).toBe("Delay2");
  });
  it("keeps a stable camera across frames and handles empty traces", () => {
    const frames = framesFromEntityStats({ poseTrace: [], animationFrames: [
      { t: 0, entities: [{ id: "a", x: 0, y: 2 }, null] },
      { t: 1, entities: [{ id: "a", x: 6, y: 10 }, { id: "b", x: Infinity, y: 0 }] },
    ] });
    expect(frames.map(f => f.entities.length)).toEqual([1, 1]);
    expect(sceneBounds(frames)).toEqual({ x: 3, y: 6, radius: 5 });
    expect(sceneBounds([]).radius).toBe(1);
    expect(framesFromEntityStats(null)).toEqual([]);
  });
});
