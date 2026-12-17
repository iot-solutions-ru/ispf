export type PoseEntity = { id: number | string; x: number; y: number; type?: string };
export type PoseFrame = { t: number; entities: PoseEntity[] };
export type PosePlayback = { frames: PoseFrame[]; index: number };

export const EMPTY_POSE: PosePlayback = { frames: [], index: 0 };
export const POSE_BUFFER_CAP = 200;

/** Pure: append a live frame, cap buffer, keep scrub on the same frame (or follow live). */
export function appendPoseFrame(prev: PosePlayback, frame: PoseFrame): PosePlayback {
  const appended = prev.frames.length > 0 ? [...prev.frames, frame] : [frame];
  const dropped = Math.max(0, appended.length - POSE_BUFFER_CAP);
  const frames = dropped > 0 ? appended.slice(dropped) : appended;
  const followLive = prev.index >= prev.frames.length - 1;
  const index = followLive
    ? frames.length - 1
    : Math.max(0, Math.min(prev.index - dropped, frames.length - 1));
  return { frames, index };
}
