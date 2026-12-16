import type { EntityDot } from "../canvas2d/SimCanvas2D";

export type PoseRow = {
  t?: number;
  entityId?: number | string;
  x?: number;
  y?: number;
  type?: string;
  action?: string;
};

export type AnimationFrame = {
  t: number;
  entities: Array<{ id: number | string; x: number; y: number; type?: string }>;
};

/** Prefer server animationFrames; else rebuild latest poses from poseTrace rows. */
export function framesFromEntityStats(stats: Record<string, unknown> | null | undefined): AnimationFrame[] {
  if (!stats) {
    return [];
  }
  const frames = stats.animationFrames;
  if (Array.isArray(frames) && frames.length > 0) {
    return frames.filter((f): f is AnimationFrame => !!f && typeof f === "object" && Array.isArray((f as AnimationFrame).entities));
  }
  const pose = stats.poseTrace;
  if (!Array.isArray(pose) || pose.length === 0) {
    return [];
  }
  const byTick = new Map<number, Map<string | number, { id: number | string; x: number; y: number; type?: string }>>();
  for (const raw of pose) {
    if (!raw || typeof raw !== "object") continue;
    const row = raw as PoseRow;
    if (typeof row.x !== "number" || typeof row.y !== "number") continue;
    const t = typeof row.t === "number" ? row.t : 0;
    const id = row.entityId ?? 0;
    let at = byTick.get(t);
    if (!at) {
      at = new Map();
      byTick.set(t, at);
    }
    at.set(id, { id, x: row.x, y: row.y, type: typeof row.type === "string" ? row.type : undefined });
  }
  return [...byTick.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([t, map]) => ({ t, entities: [...map.values()] }));
}

/** Scale model coordinates into canvas pixels (preserves color/shape/type). */
export function scaleEntitiesToCanvas(
  entities: Array<{
    id: number | string;
    x: number;
    y: number;
    color?: string;
    shape?: "circle" | "rect";
    type?: string;
  }>,
  width: number,
  height: number,
  pad = 24,
): EntityDot[] {
  if (entities.length === 0) {
    return [];
  }
  let minX = Infinity;
  let maxX = -Infinity;
  let minY = Infinity;
  let maxY = -Infinity;
  for (const e of entities) {
    minX = Math.min(minX, e.x);
    maxX = Math.max(maxX, e.x);
    minY = Math.min(minY, e.y);
    maxY = Math.max(maxY, e.y);
  }
  const spanX = Math.max(1e-6, maxX - minX);
  const spanY = Math.max(1e-6, maxY - minY);
  const usableW = Math.max(1, width - pad * 2);
  const usableH = Math.max(1, height - pad * 2);
  return entities.map((e) => ({
    id: e.id,
    x: pad + ((e.x - minX) / spanX) * usableW,
    y: pad + ((e.y - minY) / spanY) * usableH,
    color: e.color,
    shape: e.shape,
  }));
}
