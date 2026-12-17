import { describe, expect, it } from "vitest";
import { isWagonType, stylePoseEntities } from "./entityStyle";
import { framesFromEntityStats, scaleEntitiesToCanvas } from "./posesFromTrace";

describe("posesFromTrace", () => {
  it("prefers animationFrames when present", () => {
    const frames = framesFromEntityStats({
      animationFrames: [{ t: 1, entities: [{ id: 1, x: 10, y: 20 }] }],
      poseTrace: [{ t: 9, entityId: 1, x: 0, y: 0 }],
    });
    expect(frames).toHaveLength(1);
    expect(frames[0].t).toBe(1);
  });

  it("rebuilds frames from poseTrace", () => {
    const frames = framesFromEntityStats({
      poseTrace: [
        { t: 0, entityId: 1, x: 0, y: 0 },
        { t: 5, entityId: 1, x: 10, y: 0 },
      ],
    });
    expect(frames).toHaveLength(2);
    expect(frames[1].entities[0].x).toBe(10);
  });

  it("preserves entity type from poseTrace for multi-entity / wagon styling", () => {
    const frames = framesFromEntityStats({
      poseTrace: [
        { t: 0, entityId: 1, x: 0, y: 0, type: "Wagon" },
        { t: 0, entityId: 2, x: 5, y: 5, type: "Tractor" },
      ],
    });
    expect(frames).toHaveLength(1);
    expect(frames[0].entities).toHaveLength(2);
    const wagon = frames[0].entities.find((e) => e.id === 1);
    expect(wagon?.type).toBe("Wagon");
  });

  it("scales entities into canvas bounds", () => {
    const scaled = scaleEntitiesToCanvas(
      [
        { id: 1, x: 0, y: 0 },
        { id: 2, x: 100, y: 50 },
      ],
      200,
      100,
      0,
    );
    expect(scaled[0].x).toBe(0);
    expect(scaled[1].x).toBe(200);
  });
});

describe("entityStyle", () => {
  it("detects Wagon types and filters/styles them", () => {
    expect(isWagonType("Wagon")).toBe(true);
    expect(isWagonType("tractor")).toBe(false);
    const styled = stylePoseEntities(
      [
        { id: 1, x: 0, y: 0, type: "Wagon" },
        { id: 2, x: 1, y: 1, type: "Tractor" },
      ],
      { wagonsOnly: true },
    );
    expect(styled).toHaveLength(1);
    expect(styled[0].shape).toBe("rect");
    expect(styled[0].color).toBe("#f59e0b");
  });
});
