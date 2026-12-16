import { describe, expect, it } from "vitest";
import { SimViewer3D } from "./SimViewer3D.ts";

describe("SimViewer3D stub", () => {
  it("constructs and tracks entities", () => {
    const el = document.createElement("div");
    const viewer = new SimViewer3D();
    viewer.create(el);
    viewer.setEntities([{ id: 1, x: 0, y: 0, z: 0 }]);
    expect(viewer.getEntities()).toHaveLength(1);
    viewer.dispose();
  });
});