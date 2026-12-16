import { describe, expect, it } from "vitest";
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
