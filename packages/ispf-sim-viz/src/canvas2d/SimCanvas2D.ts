export type EntityDot = {
  id: string | number;
  x: number;
  y: number;
  color?: string;
  /** Wagon-style markers use {@code rect}; default circle. */
  shape?: "circle" | "rect";
};

/**
 * Lightweight Canvas2D entity plotter (up to N entities). Used by web-console Run tab previews.
 * Draws multiple entities along a network (per-entity type/shape when present).
 */
export class SimCanvas2D {
  private readonly canvas: HTMLCanvasElement;
  private readonly ctx: CanvasRenderingContext2D;

  constructor(canvas: HTMLCanvasElement) {
    this.canvas = canvas;
    const ctx = canvas.getContext("2d");
    if (!ctx) {
      throw new Error("2d context unavailable");
    }
    this.ctx = ctx;
  }

  setEntities(entities: EntityDot[], radius = 4): void {
    const { ctx, canvas } = this;
    ctx.clearRect(0, 0, canvas.width, canvas.height);
    ctx.fillStyle = "#1a1a2e";
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    for (const e of entities) {
      ctx.fillStyle = e.color ?? "#4cc9f0";
      if (e.shape === "rect") {
        const w = radius * 2.4;
        const h = radius * 1.6;
        ctx.fillRect(e.x - w / 2, e.y - h / 2, w, h);
      } else {
        ctx.beginPath();
        ctx.arc(e.x, e.y, radius, 0, Math.PI * 2);
        ctx.fill();
      }
    }
  }

  /**
   * Measures how many animation frames were scheduled in {@code windowMs} while rendering
   * {@code entityCount} entities once per frame. In jsdom there is no real display pipeline —
   * callers must not treat the numeric result as a 30fps SLA.
   */
  async measureFps(entityCount: number, windowMs = 200): Promise<{ frames: number; fps: number }> {
    let frames = 0;
    const entities: EntityDot[] = [];
    for (let i = 0; i < entityCount; i++) {
      entities.push({ id: i, x: (i * 17) % this.canvas.width, y: (i * 23) % this.canvas.height });
    }
    const start = performance.now();
    await new Promise<void>((resolve) => {
      const tick = () => {
        this.setEntities(entities);
        frames += 1;
        if (performance.now() - start >= windowMs) {
          resolve();
          return;
        }
        requestAnimationFrame(tick);
      };
      requestAnimationFrame(tick);
    });
    const elapsedSec = Math.max(0.001, (performance.now() - start) / 1000);
    return { frames, fps: frames / elapsedSec };
  }
}
