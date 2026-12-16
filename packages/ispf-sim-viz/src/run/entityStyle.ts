import type { EntityDot } from "../canvas2d/SimCanvas2D";

export type PoseEntity = {
  id: number | string;
  x: number;
  y: number;
  type?: string;
  color?: string;
  shape?: "circle" | "rect";
};

const WAGON_RE = /wagon/i;

/** True when entity type looks like a Wagon (NMTP agent id / typeId). */
export function isWagonType(type: string | undefined | null): boolean {
  return typeof type === "string" && WAGON_RE.test(type);
}

/**
 * Style pose entities for 2D canvas: Wagons as amber rectangles, others cyan circles.
 * Optional {@code wagonsOnly} drops non-wagon entities (NMTP Run-tab filter).
 */
export function stylePoseEntities(
  entities: Array<{ id: number | string; x: number; y: number; type?: string; color?: string }>,
  opts?: { wagonsOnly?: boolean },
): PoseEntity[] {
  const out: PoseEntity[] = [];
  for (const e of entities) {
    const wagon = isWagonType(e.type);
    if (opts?.wagonsOnly && !wagon) {
      continue;
    }
    out.push({
      id: e.id,
      x: e.x,
      y: e.y,
      type: e.type,
      color: e.color ?? (wagon ? "#f59e0b" : "#4cc9f0"),
      shape: wagon ? "rect" : "circle",
    });
  }
  return out;
}

/** Map styled poses into {@link EntityDot} (shape carried for SimCanvas2D). */
export function toEntityDots(entities: PoseEntity[]): EntityDot[] {
  return entities.map((e) => ({
    id: e.id,
    x: e.x,
    y: e.y,
    color: e.color,
    shape: e.shape,
  }));
}
