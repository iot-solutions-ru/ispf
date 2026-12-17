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

  it("loadGltf returns soft failure when WebGL/loader unavailable", async () => {
    const el = document.createElement("div");
    const viewer = new SimViewer3D();
    viewer.create(el);
    const result = await viewer.loadGltf("examples/sim-libraries/asset-pack-3d/models/cube.gltf");
    // jsdom typically has no WebGL; without a scene the loader path must not throw.
    expect(result.ok).toBe(false);
    expect(result.reason === "no-webgl" || result.reason === "loader-unavailable" || result.reason === "load-failed").toBe(
      true,
    );
    viewer.dispose();
  });
});
