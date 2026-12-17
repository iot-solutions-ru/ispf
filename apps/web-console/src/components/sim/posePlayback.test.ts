import { describe, expect, it } from "vitest";
import { POSE_BUFFER_CAP, appendPoseFrame, type PoseFrame, type PosePlayback } from "./posePlayback";

function frame(t: number): PoseFrame {
  return { t, entities: [{ id: 1, x: t, y: 0, type: "Wagon" }] };
}

describe("appendPoseFrame", () => {
  it("follows live when index is on the newest frame", () => {
    let state: PosePlayback = { frames: [frame(0)], index: 0 };
    state = appendPoseFrame(state, frame(1));
    expect(state.frames).toHaveLength(2);
    expect(state.index).toBe(1);
  });

  it("keeps scrubbed index stable across buffer rollover", () => {
    let state: PosePlayback = { frames: [], index: 0 };
    for (let t = 0; t < POSE_BUFFER_CAP; t++) {
      state = appendPoseFrame(state, frame(t));
    }
    // Scrub to an early frame (index 5).
    state = { ...state, index: 5 };
    const held = state.frames[5];
    state = appendPoseFrame(state, frame(POSE_BUFFER_CAP));
    expect(state.frames).toHaveLength(POSE_BUFFER_CAP);
    expect(state.index).toBe(4);
    expect(state.frames[state.index]).toEqual(held);
  });

  it("is pure under double invocation (StrictMode)", () => {
    const prev: PosePlayback = { frames: [frame(0), frame(1)], index: 0 };
    const once = appendPoseFrame(prev, frame(2));
    const twice = appendPoseFrame(prev, frame(2));
    expect(once).toEqual(twice);
    expect(once.index).toBe(0);
    expect(once.frames).toHaveLength(3);
  });
});
