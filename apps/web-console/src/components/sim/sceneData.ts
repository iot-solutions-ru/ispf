import type { PoseEntity, PoseFrame } from "./posePlayback";

export function validPoint(value: unknown): value is PoseEntity {
  if (!value || typeof value !== "object") return false;
  const point = value as Partial<PoseEntity>;
  return (typeof point.id === "string" || typeof point.id === "number") &&
    Number.isFinite(point.x) && Number.isFinite(point.y);
}

export function framesFromEntityStats(stats: Record<string, unknown> | null): PoseFrame[] {
  for (const trace of [stats?.poseTrace, stats?.animationFrames]) {
    if (!Array.isArray(trace)) continue;
    const frames: PoseFrame[] = [];
    for (const row of trace) {
      if (!Array.isArray(row?.entities)) continue;
      const t = Number(row.t ?? row.time ?? frames.length);
      if (Number.isFinite(t)) frames.push({ t, entities: row.entities.filter(validPoint) });
    }
    if (frames.length) return frames;
  }
  return [];
}

// Fit the entire replay once, so a moving entity does not drag the camera with it.
export function sceneBounds(frames: PoseFrame[]) {
  let left = Infinity, right = -Infinity, top = Infinity, bottom = -Infinity;
  for (const frame of frames) {
    for (const e of frame.entities) {
      if (!validPoint(e)) continue;
      left = Math.min(e.x, left);
      right = Math.max(e.x, right);
      top = Math.min(e.y, top);
      bottom = Math.max(e.y, bottom);
    }
  }
  if (!Number.isFinite(left)) return { x: 0, y: 0, radius: 1 };
  return { x: (left + right) / 2, y: (top + bottom) / 2,
    radius: Math.hypot(right - left, bottom - top) / 2 || 1 };
}
