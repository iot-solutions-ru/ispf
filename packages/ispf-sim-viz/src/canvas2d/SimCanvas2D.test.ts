import { describe, expect, it, vi } from "vitest";
import { SimCanvas2D } from "./SimCanvas2D.ts";

describe("SimCanvas2D", () => {
  it("exposes measureFps API", async () => {
    const stubCtx = {
      clearRect: () => undefined,
      fillRect: () => undefined,
      beginPath: () => undefined,
      arc: () => undefined,
      fill: () => undefined,
      set fillStyle(_: string) {},
    };
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(stubCtx as unknown as CanvasRenderingContext2D);
    const canvas = document.createElement("canvas");
    canvas.width = 320;
    canvas.height = 200;
    const view = new SimCanvas2D(canvas);
    const sample = await view.measureFps(50, 50);
    expect(sample.frames).toBeGreaterThan(0);
    expect(typeof sample.fps).toBe("number");
  });
});