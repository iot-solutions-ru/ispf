import { describe, expect, it } from "vitest";
import { SimViewer3D } from "./SimViewer3D";

describe("SimViewer3D beta", () => {
  it("constructs and tracks entities (WebGL optional in jsdom)", () => {
    const el = document.createElement("div");
    el.style.width = "320px";
    el.style.height = "240px";
    const viewer = new SimViewer3D();
    viewer.create(el);
    expect(el.dataset.ispfSimViewer3d === "beta" || el.dataset.ispfSimViewer3d === "beta-no-webgl").toBe(
      true,
    );
    viewer.setEntities([{ id: 1, x: 0, y: 0, z: 0 }]);
    expect(viewer.getEntities()).toHaveLength(1);
    expect(viewer.getMode()).not.toBeUndefined();
    viewer.dispose();
  });
});
